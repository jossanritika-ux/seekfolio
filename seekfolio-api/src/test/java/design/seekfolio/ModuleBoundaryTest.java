package design.seekfolio;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import design.seekfolio.jobs.Job;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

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
}
