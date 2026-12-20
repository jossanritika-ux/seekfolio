package design.seekfolio.shared;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The one way this application builds a JSON mapper. Everything it parses (board payloads, Hunter's
 * answer) is written by a stranger, so the mapper is set up to distrust it:
 *
 * <ul>
 *   <li><strong>No polymorphic deserialization.</strong> Default typing is off, and a base type that
 *       would let the document choose any class ({@code Object}, {@code Serializable}, ...) is
 *       refused even where an annotation asks for it. The document never names a Java class.</li>
 *   <li><strong>Unknown properties are skipped, never bound.</strong> Sources add fields without
 *       notice; that must not fail a crawl, and an unexpected field must not reach an object.</li>
 *   <li><strong>Explicit stream limits</strong> on nesting depth, string, name and number length and
 *       document length, so a hostile document cannot exhaust the stack or the heap. The document
 *       limit sits above the HTTP client's list response cap
 *       ({@code seekfolio.ingest.http.max-list-response-size}, the larger of its two caps); the cap
 *       stops a body, this stops a document that got past it.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class JacksonConfig {

    /** Deeper than any real posting document (about ten levels), far below the stack. */
    public static final int MAX_NESTING_DEPTH = 100;
    /** A single description; the whole response is capped lower than this by the HTTP client unless it is a list. */
    public static final int MAX_STRING_LENGTH = 5_000_000;
    public static final int MAX_NAME_LENGTH = 1_000;
    public static final int MAX_NUMBER_LENGTH = 100;
    /**
     * Characters in one document. Must stay at or above the HTTP client's
     * {@code max-list-response-size} (32 MB): a legitimate Ashby or Lever list is read whole.
     */
    public static final long MAX_DOCUMENT_LENGTH = 40_000_000L;

    /** The limits the mapper's parsers enforce. */
    public static StreamReadConstraints streamReadConstraints() {
        return StreamReadConstraints.builder()
                .maxNestingDepth(MAX_NESTING_DEPTH)
                .maxStringLength(MAX_STRING_LENGTH)
                .maxNameLength(MAX_NAME_LENGTH)
                .maxNumberLength(MAX_NUMBER_LENGTH)
                .maxDocumentLength(MAX_DOCUMENT_LENGTH)
                .build();
    }

    /** A new hardened mapper. Callers keep one in a constant; mappers are thread-safe once configured. */
    public static ObjectMapper hardenedMapper() {
        JsonFactory factory = JsonFactory.builder().streamReadConstraints(streamReadConstraints()).build();
        ObjectMapper mapper = new ObjectMapper(factory);
        harden(mapper);
        return mapper;
    }

    /** Applies the hardening to a mapper someone else built (the Spring-managed one). */
    static void harden(ObjectMapper mapper) {
        mapper.getFactory().setStreamReadConstraints(streamReadConstraints());
        mapper.deactivateDefaultTyping();
        mapper.enable(MapperFeature.BLOCK_UNSAFE_POLYMORPHIC_BASE_TYPES);
        mapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    /** The mapper Spring Boot builds for the web layer gets the same hardening. */
    @Bean
    static Jackson2ObjectMapperBuilderCustomizer hardenedJackson() {
        return builder -> builder.postConfigurer(JacksonConfig::harden);
    }
}
