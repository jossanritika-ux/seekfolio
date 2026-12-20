package design.seekfolio;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * Spec §3: the {@code ingest} -> {@code jobs} dependency is one-way, and that
 * is enforced mechanically rather than by convention. This passes trivially
 * today and fails the moment someone reverses the dependency.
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
                .allowEmptyShould(true)
                .check(PRODUCTION_CLASSES);
    }
}
