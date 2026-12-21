package design.seekfolio.ingest;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The job families of {@code seekfolio.ingest.families}: what the shipped application.yml keeps, that a
 * family can be switched off from the environment, and that a bad expression stops the start-up.
 */
class JobFamiliesTest {

    @EnableConfigurationProperties(IngestProperties.class)
    static class Config {
    }

    /** The shipped application.yml, with {@code env} as the process environment. */
    private static ApplicationContextRunner shipped(Map<String, Object> env) {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withInitializer(ctx -> ctx.getEnvironment().getPropertySources()
                        .addFirst(new SystemEnvironmentPropertySource("systemEnvironment", env)))
                .withUserConfiguration(Config.class);
    }

    private static JobFamilies configured(Map<String, Object> env) {
        JobFamilies[] out = new JobFamilies[1];
        shipped(env).run(ctx -> out[0] = new JobFamilies(ctx.getBean(IngestProperties.class)));
        return out[0];
    }

    private static final List<String> DESIGN = List.of("Senior Product Designer", "UX Researcher / Design Lead",
            "Brand Design Manager", "DESIGNER, Growth");
    private static final List<String> TECH = List.of("Staff Software Engineer", "Backend Developer",
            "Data Scientist, Ads", "Machine Learning Researcher", "DevOps Lead", "Senior SRE", "Product Manager, Payments",
            "Solutions Architect", "Security Engineer");
    private static final List<String> SALES = List.of("Account Executive, Enterprise", "Sales Development Representative",
            "Customer Success Manager", "BDR, EMEA", "Solutions Consultant", "Business Development Lead");
    private static final List<String> MARKETING = List.of("Product Marketing Manager", "Growth Lead",
            "Content Writer", "Director of Communications", "SEO Specialist", "Demand Gen Manager", "Brand Strategist");
    private static final List<String> NONE = List.of("Office Manager", "Accountant", "Legal Counsel", "Barista",
            "Recruiter, Engineering", "Executive Assistant", "Warehouse Associate", "Director of People");

    @Test
    void aNamedFamilyAnswersByItsOwnRuleWhetherOrNotTheCrawlKeepsIt() {
        JobFamilies families = configured(Map.of("SEEKFOLIO_INGEST_FAMILIES_SALES_ENABLED", "false"));

        assertThat(families.fits("design", "Senior Product Designer")).isTrue();
        assertThat(families.fits("design", "Mechanical Design Engineer")).isFalse();
        assertThat(families.fits("tech", "Staff Software Engineer")).isTrue();
        assertThat(families.fits("sales", "Account Executive, Enterprise")).isTrue();
        assertThat(families.matches("Account Executive, Enterprise")).isFalse();
        assertThat(families.fits("marketing", "Product Marketing Manager")).isTrue();
        assertThat(families.fits("design", "Barista")).isFalse();
    }

    @Test
    void aFamilyThatIsNotOneOfTheFourOrATitleThatIsNullFitsNothingAndFailsNothing() {
        JobFamilies families = configured(Map.of());

        assertThat(families.fits("legal", "Legal Counsel")).isFalse();
        assertThat(families.fits(null, "Product Designer")).isFalse();
        assertThat(families.fits("DESIGN", "Product Designer")).isFalse();
        assertThat(families.fits("design", null)).isFalse();
    }

    @Test
    void theShippedDefaultKeepsDesignTechSalesAndMarketingTitlesOnly() {
        JobFamilies families = configured(Map.of());

        for (List<String> titles : List.of(DESIGN, TECH, SALES, MARKETING)) {
            titles.forEach(t -> assertThat(families.matches(t)).as(t).isTrue());
        }
        NONE.forEach(t -> assertThat(families.matches(t)).as(t).isFalse());
        assertThat(families.legacyFreshExtras()).isFalse();
    }

    @Test
    void designKeepsTheRuleLiveJsHadAndItsExcludes() {
        JobFamilies families = configured(Map.of(
                "SEEKFOLIO_INGEST_FAMILIES_TECH_ENABLED", "false", "SEEKFOLIO_INGEST_FAMILIES_SALES_ENABLED", "false",
                "SEEKFOLIO_INGEST_FAMILIES_MARKETING_ENABLED", "false"));

        assertThat(families.matches("Product Designer")).isTrue();
        assertThat(families.matches("INTERACTION DESIGNER")).isTrue();
        for (String notDesign : List.of("Design Engineer", "Instructional Designer", "Recruiter, Design", "ASIC Design",
                "Mechanical Design Lead", "Program Manager, Design", "Software Engineer")) {
            assertThat(families.matches(notDesign)).as(notDesign).isFalse();
        }
    }

    @Test
    void anExcludeOfOneFamilyDoesNotStopAnotherFamilyKeepingTheTitle() {
        JobFamilies families = configured(Map.of());

        // Design excludes "engineer", yet tech keeps it.
        assertThat(families.matches("Design Engineer")).isTrue();
        // Tech excludes "mechanical" and nothing else keeps it.
        assertThat(families.matches("Mechanical Engineer")).isFalse();
        assertThat(families.matches("Sales Recruiter")).isFalse();
    }

    @Test
    void shortWordsMatchOnlyAsWholeWords() {
        JobFamilies families = configured(Map.of());

        assertThat(families.matches("SRE")).isTrue();
        assertThat(families.matches("Resrever Clerk")).isFalse();
        assertThat(families.matches("Obdrate Clerk")).isFalse();
    }

    @Test
    void aNullTitleReadsAsTheTextNullAndIsNotKept() {
        assertThat(configured(Map.of()).matches(null)).isFalse();
    }

    @Test
    void aFamilySwitchedOffByTheEnvironmentDropsItsPostingsAndNoOthers() {
        JobFamilies noSales = configured(Map.of("SEEKFOLIO_INGEST_FAMILIES_SALES_ENABLED", "false"));
        SALES.forEach(t -> assertThat(noSales.matches(t)).as(t).isFalse());
        TECH.forEach(t -> assertThat(noSales.matches(t)).as(t).isTrue());
        MARKETING.forEach(t -> assertThat(noSales.matches(t)).as(t).isTrue());
        DESIGN.forEach(t -> assertThat(noSales.matches(t)).as(t).isTrue());

        JobFamilies noTech = configured(Map.of("SEEKFOLIO_INGEST_FAMILIES_TECH_ENABLED", "false"));
        assertThat(noTech.matches("Staff Software Engineer")).isFalse();
        assertThat(noTech.matches("Machine Learning Researcher")).isFalse();
        assertThat(noTech.matches("Account Executive, Enterprise")).isTrue();

        JobFamilies noMarketing = configured(Map.of("SEEKFOLIO_INGEST_FAMILIES_MARKETING_ENABLED", "false"));
        assertThat(noMarketing.matches("SEO Specialist")).isFalse();
        assertThat(noMarketing.matches("Content Writer")).isFalse();

        JobFamilies noDesign = configured(Map.of("SEEKFOLIO_INGEST_FAMILIES_DESIGN_ENABLED", "false"));
        assertThat(noDesign.matches("Senior Product Designer")).isFalse();
        assertThat(noDesign.matches("Staff Software Engineer")).isTrue();
    }

    @Test
    void everyFamilyOffKeepsNothing() {
        JobFamilies none = configured(Map.of("SEEKFOLIO_INGEST_FAMILIES_DESIGN_ENABLED", "false",
                "SEEKFOLIO_INGEST_FAMILIES_TECH_ENABLED", "false", "SEEKFOLIO_INGEST_FAMILIES_SALES_ENABLED", "false",
                "SEEKFOLIO_INGEST_FAMILIES_MARKETING_ENABLED", "false"));

        List.of(DESIGN, TECH, SALES, MARKETING).forEach(titles ->
                titles.forEach(t -> assertThat(none.matches(t)).as(t).isFalse()));
    }

    @Test
    void anIncludeListFromTheEnvironmentReplacesTheYamlList() {
        JobFamilies families = configured(Map.of("SEEKFOLIO_INGEST_FAMILIES_SALES_INCLUDE_0", "barista"));

        assertThat(families.matches("Barista")).isTrue();
        assertThat(families.matches("Account Executive, Enterprise")).isFalse();
    }

    @Test
    void anInvalidExpressionStopsStartUpNamingTheFamilyListAndPositionButNotTheExpression() {
        shipped(Map.of("SEEKFOLIO_INGEST_FAMILIES_TECH_INCLUDE_0", "engineer", "SEEKFOLIO_INGEST_FAMILIES_TECH_INCLUDE_1",
                "dev(eloper"))
                .run(ctx -> {
                    assertThat(ctx).hasFailed();
                    Throwable root = rootCause(ctx.getStartupFailure());
                    assertThat(root).isInstanceOf(IllegalArgumentException.class);
                    assertThat(root.getMessage()).isEqualTo("seekfolio.ingest.families.tech.include[1] is not a valid "
                            + "regular expression: Unclosed group");
                    assertThat(root.getMessage()).doesNotContain("dev(eloper");
                });

        shipped(Map.of("SEEKFOLIO_INGEST_FAMILIES_SALES_EXCLUDE_0", "[a-"))
                .run(ctx -> assertThat(rootCause(ctx.getStartupFailure()).getMessage())
                        .startsWith("seekfolio.ingest.families.sales.exclude[0] is not a valid regular expression"));
    }

    @Test
    void withNoFamiliesConfiguredOnlyDesignIsOnAsLiveJsHadIt() {
        IngestProperties properties = new IngestProperties(List.of());
        JobFamilies families = new JobFamilies(properties);

        assertThat(families.matches("Product Designer")).isTrue();
        assertThat(families.matches("Design Engineer")).isFalse();
        assertThat(families.matches("Account Executive")).isFalse();
        assertThat(families.legacyFreshExtras()).isFalse();
    }

    @Test
    void theLegacyRuleIsDesignOnlyWithTheFreshExtras() {
        JobFamilies legacy = JobFamilies.legacy();

        assertThat(legacy.matches("Product Designer")).isTrue();
        assertThat(legacy.matches("Software Engineer")).isFalse();
        assertThat(legacy.legacyFreshExtras()).isTrue();
    }

    @Test
    void aFamilyMissingFromTheConfigurationIsOffAndAnEmptyIncludeKeepsNothing() {
        IngestProperties.Families families = new IngestProperties.Families(
                new IngestProperties.Family(true, List.of(), null), null, null, null);

        assertThat(families.tech().enabled()).isFalse();
        assertThatThrownBy(() -> new IngestProperties.Families(
                new IngestProperties.Family(true, List.of("("), null), null, null, null))
                .hasMessageContaining("families.design.include[0]");
    }

    private static Throwable rootCause(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }
}
