package design.seekfolio.security;

import java.util.Map;
import java.util.Properties;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import design.seekfolio.shared.JacksonConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.unit.DataSize;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the JSON mapper does with a hostile document, and that every parser in the application is
 * that mapper. The HTTP size cap is proved against the real client in {@code PoliteHttpClientTest}
 * ({@code aMultiMegabyteBodyIsCutOffLongBeforeItIsRead}), which can reach the client's test wiring.
 */
class JacksonHardeningTest {

    private static final ObjectMapper MAPPER = JacksonConfig.hardenedMapper();

    /** A class a document must never be able to make us instantiate. */
    public static final class Gadget {
        static boolean built;

        public Gadget() {
            built = true;
        }
    }

    /** What a careless model class looks like: the document picks the class of {@code payload}. */
    public static final class Careless {
        @JsonTypeInfo(use = JsonTypeInfo.Id.CLASS)
        public Object payload;
    }

    public static final class Profile {
        public String name;
        public boolean admin;
    }

    private static String gadgetDocument() {
        return "{\"payload\":{\"@class\":\"" + Gadget.class.getName() + "\"}}";
    }

    private static String nested(int depth) {
        return "[".repeat(depth) + "]".repeat(depth);
    }

    // ---- polymorphism -----------------------------------------------------------------------

    @Test
    void polymorphicDeserializationIsDisabled() {
        String document = gadgetDocument();
        Gadget.built = false;

        // The control: a plain mapper does what the document says and builds the class it names.
        try {
            new ObjectMapper().readValue(document, Careless.class);
        } catch (JsonProcessingException e) {
            throw new AssertionError("the control mapper should accept the document", e);
        }
        assertThat(Gadget.built).as("a plain mapper instantiates the class the document names").isTrue();

        Gadget.built = false;
        assertThatThrownBy(() -> MAPPER.readValue(document, Careless.class)).isInstanceOf(JsonProcessingException.class);
        assertThat(Gadget.built).as("the hardened mapper never instantiates it").isFalse();
    }

    @Test
    void aClassNameInsideAnUntypedDocumentIsJustText() throws Exception {
        Object parsed = MAPPER.readValue("{\"@class\":\"" + Gadget.class.getName() + "\"}", Object.class);

        assertThat(parsed).isEqualTo(Map.of("@class", Gadget.class.getName()));
    }

    // ---- unknown properties -----------------------------------------------------------------

    @Test
    void unknownJsonPropertiesDoNotFailButAreNotBound() throws Exception {
        Profile profile = MAPPER.readValue(
                "{\"name\":\"ada\",\"isAdmin\":true,\"role\":\"root\",\"nested\":{\"admin\":true}}", Profile.class);

        assertThat(profile.name).isEqualTo("ada");
        assertThat(profile.admin).as("a property that is not in the model reaches nothing").isFalse();
    }

    // ---- stream limits ----------------------------------------------------------------------

    @Test
    void aDocumentAtTheDepthLimitParsesAndOneLevelDeeperIsRefused() throws Exception {
        assertThat(MAPPER.readTree(nested(JacksonConfig.MAX_NESTING_DEPTH)).isArray()).isTrue();

        assertThatThrownBy(() -> MAPPER.readTree(nested(JacksonConfig.MAX_NESTING_DEPTH + 1)))
                .isInstanceOf(JsonProcessingException.class).hasMessageContaining("nesting depth");
    }

    @Test
    void aHundredThousandDeepDocumentIsRefusedWithoutExhaustingTheStack() {
        assertThatThrownBy(() -> MAPPER.readTree(nested(100_000))).isInstanceOf(JsonProcessingException.class);
    }

    @Test
    void anOverlongStringIsRefused() {
        String huge = "{\"d\":\"" + "x".repeat(JacksonConfig.MAX_STRING_LENGTH + 1) + "\"}";

        assertThatThrownBy(() -> MAPPER.readTree(huge)).isInstanceOf(JsonProcessingException.class)
                .hasMessageContaining("String value length");
    }

    @Test
    void anOverlongPropertyNameIsRefused() {
        String doc = "{\"" + "k".repeat(JacksonConfig.MAX_NAME_LENGTH + 1) + "\":1}";

        assertThatThrownBy(() -> MAPPER.readTree(doc)).isInstanceOf(JsonProcessingException.class);
    }

    @Test
    void anOverlongNumberIsRefused() {
        String doc = "[" + "9".repeat(JacksonConfig.MAX_NUMBER_LENGTH + 1) + "]";

        assertThatThrownBy(() -> MAPPER.readTree(doc)).isInstanceOf(JsonProcessingException.class);
    }

    @Test
    void aDocumentLongerThanTheLimitIsRefused() {
        // Many short strings: no single one trips the string limit, only the document total does.
        String piece = "\"" + "x".repeat(1_000) + "\",";
        String doc = "[" + piece.repeat((int) (JacksonConfig.MAX_DOCUMENT_LENGTH / piece.length()) + 10) + "1]";

        assertThatThrownBy(() -> MAPPER.readTree(doc)).isInstanceOf(JsonProcessingException.class)
                .hasMessageContaining("Document length");
    }

    @Test
    void theDocumentLimitIsNotBelowEitherHttpResponseCap() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        Properties properties = yaml.getObject();
        DataSize list = DataSize.parse(properties.getProperty("seekfolio.ingest.http.max-list-response-size"));
        DataSize detail = DataSize.parse(properties.getProperty("seekfolio.ingest.http.max-detail-response-size"));

        assertThat(list).as("the list cap is the larger one").isGreaterThan(detail);
        assertThat(JacksonConfig.MAX_DOCUMENT_LENGTH)
                .as("a body the client accepts must be a document the mapper accepts")
                .isGreaterThanOrEqualTo(list.toBytes());
        assertThat(JacksonConfig.MAX_DOCUMENT_LENGTH).isGreaterThanOrEqualTo(detail.toBytes());
    }

    @Test
    void aValidDocumentAsLargeAsTheListCapIsAccepted() throws Exception {
        // Many short strings: a list document the size of the largest response the client lets through.
        String piece = "\"" + "x".repeat(1_000) + "\",";
        long listCap = 32L * 1024 * 1024;
        String doc = "[" + piece.repeat((int) (listCap / piece.length())) + "1]";

        assertThat((long) doc.length()).isGreaterThan(listCap - piece.length()).isLessThanOrEqualTo(listCap);
        assertThat(MAPPER.readTree(doc).size()).isGreaterThan(30_000);
    }

    // ---- one mapper everywhere --------------------------------------------------------------

    @Test
    void theMapperSpringBuildsCarriesTheSameLimitsAndSettings() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withUserConfiguration(JacksonConfig.class)
                .run(context -> {
                    ObjectMapper managed = context.getBean(ObjectMapper.class);
                    StreamReadConstraints limits = managed.getFactory().streamReadConstraints();

                    assertThat(limits.getMaxNestingDepth()).isEqualTo(JacksonConfig.MAX_NESTING_DEPTH);
                    assertThat(limits.getMaxStringLength()).isEqualTo(JacksonConfig.MAX_STRING_LENGTH);
                    assertThat(limits.getMaxDocumentLength()).isEqualTo(JacksonConfig.MAX_DOCUMENT_LENGTH);
                    assertThatThrownBy(() -> managed.readValue(gadgetDocument(), Careless.class))
                            .isInstanceOf(JsonProcessingException.class);
                    JsonNode ok = managed.readTree("{\"a\":1}");
                    assertThat(ok.get("a").asInt()).isEqualTo(1);
                });
    }

    @Test
    void nothingButJacksonConfigBuildsAMapperOfItsOwn() {
        JavaClasses production = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("design.seekfolio");

        noClasses().that().doNotHaveFullyQualifiedName(JacksonConfig.class.getName())
                .should().callConstructorWhere(target(owner(equivalentTo(ObjectMapper.class))))
                .because("every parser must be the hardened mapper; build it with JacksonConfig.hardenedMapper()")
                .check(production);
    }
}
