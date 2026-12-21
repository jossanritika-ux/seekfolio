package design.seekfolio;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import design.seekfolio.ingest.PoliteHttpClient;
import design.seekfolio.ingest.SourceUnavailableException;
import design.seekfolio.jobs.Job;
import design.seekfolio.shared.CrawlCompleted;
import design.seekfolio.shared.CrawlEvents;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleNameStartingWith;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;

/**
 * Spec §3: the {@code ingest} -> {@code jobs} dependency is one-way, and that
 * is enforced mechanically rather than by convention. It fails the moment
 * someone reverses the dependency.
 *
 * <p>No {@code allowEmptyShould(true)}: {@code design.seekfolio.jobs} now holds
 * real classes, so the rule has something to check and an empty match would mean
 * the package had vanished — which is worth failing on, not tolerating.
 */
class ModuleBoundaryTest {

    private static final JavaClasses PRODUCTION_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("design.seekfolio");

    @Test
    void jobsModuleMustNotDependOnIngest() {
        noClasses()
                .that().resideInAPackage("design.seekfolio.jobs..")
                .should().dependOnClassesThat().resideInAPackage("design.seekfolio.ingest..")
                .because("ingest depends on jobs, never the reverse")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void jobsModuleMustNotDependOnContacts() {
        noClasses()
                .that().resideInAPackage("design.seekfolio.jobs..")
                .should().dependOnClassesThat().resideInAPackage("design.seekfolio.contacts..")
                .because("contacts is a leaf feature; jobs knows nothing of it")
                .check(PRODUCTION_CLASSES);
    }

    /**
     * Accounts sits on top: it may read jobs and use the shared pieces, and nothing it needs from the
     * rest of the application is reached any other way. (Frameworks it is built on are listed by package.)
     */
    @Test
    void accountsMayOnlyDependOnJobsSharedAndTheFrameworks() {
        classes()
                .that().resideInAPackage("design.seekfolio.accounts..")
                .should().onlyDependOnClassesThat(resideInAnyPackage(
                        "design.seekfolio.accounts..", "design.seekfolio.jobs..", "design.seekfolio.shared..",
                        "java..", "javax..", "jakarta..", "org.springframework..", "org.slf4j..",
                        "com.fasterxml.jackson..", "org.jspecify.."))
                .because("accounts is the top of the stack: jobs and shared below it, never ingest or contacts")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void nothingBelowAccountsDependsOnIt() {
        noClasses()
                .that().resideInAnyPackage("design.seekfolio.jobs..", "design.seekfolio.ingest..",
                        "design.seekfolio.contacts..", "design.seekfolio.shared..")
                .should().dependOnClassesThat().resideInAPackage("design.seekfolio.accounts..")
                .because("accounts depends on them, never the reverse; ingest tells accounts of a crawl through shared.CrawlEvents")
                .check(PRODUCTION_CLASSES);
    }

    /** The crawl publishes through the {@code CrawlEvents} interface; the in-process listener list is not its business. */
    @Test
    void ingestUsesTheCrawlEventsInterfaceOnly() {
        noClasses()
                .that().resideInAPackage("design.seekfolio.ingest..")
                .should().dependOnClassesThat(resideInAPackage("design.seekfolio.shared..")
                        .and(simpleNameStartingWith("InMemory")))
                .because("ingest publishes through shared.CrawlEvents and never names an implementation")
                .check(PRODUCTION_CLASSES);
        // The two names ingest is allowed (a rename or move would otherwise leave this rule vacuous).
        assertThat(CrawlEvents.class).isInterface();
        assertThat(CrawlCompleted.class).isNotNull();
    }

    /** Contacts reaches the network through the {@code PoliteHttpClient} interface and no other ingest class but its exception and the size-limit kind it names. */
    @Test
    void contactsMayOnlyUseTheIngestHttpInterface() {
        noClasses()
                .that().resideInAPackage("design.seekfolio.contacts..")
                .should().dependOnClassesThat(resideInAPackage("design.seekfolio.ingest..")
                        .and(not(equivalentTo(PoliteHttpClient.class)))
                        .and(not(equivalentTo(PoliteHttpClient.ResponseKind.class)))
                        .and(not(equivalentTo(SourceUnavailableException.class))))
                .orShould().dependOnClassesThat().resideInAnyPackage("design.seekfolio.jobs..", "java.net.http..",
                        "org.springframework.web.client..", "org.apache.hc..", "okhttp3..")
                .because("every outbound request goes through PoliteHttpClient; contacts owns no connection of its own")
                .check(PRODUCTION_CLASSES);
    }

    /**
     * {@code content_hash} is derived from the content, not supplied. Calling the
     * canonical constructor directly lets a caller pass any hash, so crawled
     * postings must be built with {@code Job.of}. Test code is not imported here,
     * so tests may still build deliberately inconsistent jobs.
     */
    @Test
    void jobsAreOnlyConstructedDirectlyInsideTheJobsPackage() {
        noClasses()
                .that().resideOutsideOfPackage("design.seekfolio.jobs..")
                // Any constructor of Job, not one signature: a rule pinned to the current
                // parameter list would silently stop matching when a column is added.
                .should().callConstructorWhere(target(owner(equivalentTo(Job.class))))
                .because("the content hash is derived; build postings with Job.of")
                .check(PRODUCTION_CLASSES);
    }

    /**
     * All outbound traffic goes through {@code PoliteHttpClient}, which is where rate limiting,
     * robots.txt and the host allow-list live. An adapter that opened its own connection would
     * bypass every one of them.
     */
    @Test
    void adaptersNeverUseAnHttpClientOfTheirOwn() {
        noClasses()
                .that().resideInAPackage("design.seekfolio.ingest.adapters..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "java.net.http..", "org.springframework.web.client..", "org.springframework.web.reactive..",
                        "org.springframework.http.client..", "org.apache.hc..", "org.apache.http..", "okhttp3..",
                        "com.squareup.okhttp..", "feign..", "io.netty..")
                .orShould().dependOnClassesThat(assignableTo(java.net.URLConnection.class))
                .orShould().dependOnClassesThat(assignableTo(java.net.URL.class))
                .orShould().dependOnClassesThat(assignableTo(java.net.Socket.class))
                .because("every request goes through PoliteHttpClient, so its guards cannot be bypassed")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void everyAdapterReachesTheNetworkThroughPoliteHttpClient() {
        classes()
                .that().resideInAPackage("design.seekfolio.ingest.adapters..")
                .and().haveSimpleNameEndingWith("Adapter")
                .should().dependOnClassesThat(assignableTo(PoliteHttpClient.class))
                .check(PRODUCTION_CLASSES);
    }

    /**
     * Ingestion talks to the store through the interfaces ({@code JobRepository}, {@code JobRawStore},
     * {@code CrawlStatusRepository}); the JDBC classes are the jobs module's own business.
     */
    @Test
    void ingestOnlyUsesTheStoreInterfacesNeverTheJdbcImplementations() {
        noClasses()
                .that().resideInAPackage("design.seekfolio.ingest..")
                .should().dependOnClassesThat(resideInAPackage("design.seekfolio.jobs..")
                        .and(simpleNameStartingWith("Jdbc")))
                .because("ingest depends on the jobs interfaces only")
                .check(PRODUCTION_CLASSES);
    }

    /**
     * Only the polite client opens a connection. The adapters rule above covers adapters; this one
     * covers everything else, so a new class cannot grow a back door around the allow-list.
     */
    @Test
    void onlyThePoliteClientOpensSocketsOrTls() {
        noClasses()
                .that().haveNameNotMatching("design\\.seekfolio\\.ingest\\.DefaultPoliteHttpClient(\\$.*)?")
                .should().dependOnClassesThat(assignableTo(java.net.Socket.class))
                .orShould().dependOnClassesThat().resideInAnyPackage("java.net.http..", "javax.net.ssl..")
                .orShould().dependOnClassesThat(assignableTo(java.net.URLConnection.class))
                .because("every outbound request goes through DefaultPoliteHttpClient, where the guards live")
                .check(PRODUCTION_CLASSES);
    }
}
