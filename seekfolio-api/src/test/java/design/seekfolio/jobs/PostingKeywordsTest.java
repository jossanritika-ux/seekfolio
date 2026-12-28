package design.seekfolio.jobs;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Section detection, candidate phrases and the TF-IDF rank of {@link PostingKeywords}, on synthetic postings. */
class PostingKeywordsTest {

    static final String POSTING = """
            About Northwind
            Northwind builds tools for shop owners. We are growing fast in Seattle.
            What you'll do
            - Own product analytics for the checkout funnel
            - Run experiments with A/B testing and share results through clear communication
            Minimum qualifications
            - 5+ years of experience in product design
            - Strong product analytics skills and SQL
            - Experience with design systems and Figma
            Preferred qualifications
            - Experience with growth experiments and cohort analysis
            Benefits
            - Health insurance, dental and vision
            - Generous parental leave and paid time off
            Equal Opportunity
            Northwind is an equal opportunity employer. We welcome applicants regardless of gender identity.
            """;

    private static List<String> phrases(List<PostingKeywords.Candidate> candidates) {
        return candidates.stream().map(PostingKeywords.Candidate::key).toList();
    }

    @Test
    void headingsAreRecognisedAndSorted() {
        assertThat(PostingKeywords.headingKind("Minimum Qualifications:")).isEqualTo("required");
        assertThat(PostingKeywords.headingKind("Basic qualifications")).isEqualTo("required");
        assertThat(PostingKeywords.headingKind("What you’ll bring")).isEqualTo("required");
        assertThat(PostingKeywords.headingKind("What we're looking for")).isEqualTo("required");
        assertThat(PostingKeywords.headingKind("You might be a good fit if")).isEqualTo("required");
        assertThat(PostingKeywords.headingKind("**About you**")).isEqualTo("required");
        assertThat(PostingKeywords.headingKind("Skills")).isEqualTo("required");
        assertThat(PostingKeywords.headingKind("Preferred Qualifications")).isEqualTo("preferred");
        assertThat(PostingKeywords.headingKind("Nice to have")).isEqualTo("preferred");
        assertThat(PostingKeywords.headingKind("Responsibilities")).isEqualTo("other");
        assertThat(PostingKeywords.headingKind("What you'll do")).isEqualTo("other");
        assertThat(PostingKeywords.headingKind("About the role")).isEqualTo("other");
        for (String drop : List.of("Benefits", "Perks", "Compensation", "Pay", "Salary range", "Equal Opportunity Employer",
                "EEO statement", "Accommodations", "About us", "About the company", "About Northwind", "Privacy",
                "Location", "How to apply")) {
            assertThat(PostingKeywords.headingKind(drop)).as(drop).isEqualTo("drop");
        }
        assertThat(PostingKeywords.headingKind("Own product analytics for the checkout funnel.")).isNull();
        assertThat(PostingKeywords.headingKind("We are growing")).isNull();
    }

    @Test
    void keptLinesLeaveOutAboutUsBenefitsAndEeoAndCarryTheirSection() {
        List<PostingKeywords.Line> lines = PostingKeywords.keptLines(POSTING);
        assertThat(lines).extracting(PostingKeywords.Line::section).containsOnly("required", "preferred", "other");
        assertThat(lines).extracting(PostingKeywords.Line::text)
                .noneMatch(l -> l.contains("Health") || l.contains("equal opportunity") || l.contains("shop owners"));
        assertThat(lines.get(0)).isEqualTo(new PostingKeywords.Line("- Own product analytics for the checkout funnel", "other"));
        assertThat(lines).filteredOn(l -> l.text().contains("cohort")).extracting(PostingKeywords.Line::section)
                .containsExactly("preferred");
    }

    @Test
    void withoutHeadingsTheWholeTextCountsLessItsPayBenefitAndEeoParagraphs() {
        String text = """
                You will own product analytics for our marketplace.
                The base salary range is $120,000 to $150,000.
                We are an equal opportunity employer.
                """;
        assertThat(PostingKeywords.keptLines(text)).containsExactly(
                new PostingKeywords.Line("You will own product analytics for our marketplace.", "other"));
    }

    @Test
    void benefitsAndEeoTextGiveNoKeywords() {
        String text = """
                Benefits
                Comprehensive health insurance, dental coverage, commuter stipend and a learning budget.
                Equal Opportunity
                We are an equal opportunity employer and consider applicants regardless of sexual orientation or veteran status.
                Privacy
                Read how we handle personal data.
                """;
        assertThat(PostingKeywords.candidates(text, "Acme", "Remote", 60)).isEmpty();
        assertThat(PostingKeywords.rank(PostingKeywords.candidates(text, "Acme", "Remote", 60), Map.of(), 100, 20)).isEmpty();
    }

    @Test
    void candidatesAreShortPhrasesWithoutStopwordsGenericWordsNumbersCompanyOrPlaces() {
        List<String> keys = phrases(PostingKeywords.candidates(POSTING, "Northwind", "Seattle, WA", 60));
        assertThat(keys).contains("product analytics", "product design", "growth experiment", "cohort analysis", "sql",
                "figma", "design system");
        // Once each, in running text or a responsibility: not enough for a phrase outside the vocabulary.
        assertThat(keys).doesNotContain("checkout funnel", "clear communication", "run experiment");
        assertThat(keys).allMatch(k -> k.split(" ").length <= 3);
        assertThat(keys).noneMatch(k -> k.contains("experience") || k.contains("year") || k.matches(".*\\d.*")
                || k.contains("strong") || k.contains("northwind") || k.contains("seattle") || k.contains("skill"));
        assertThat(keys).doesNotHaveDuplicates();
    }

    @Test
    void theSkillsOfTheVocabularyComeFirstByWeightWithTheirCanonicalNames() {
        List<PostingKeywords.Candidate> found = PostingKeywords.candidates(POSTING, "Northwind", "Seattle", 3);
        assertThat(found).allMatch(PostingKeywords.Candidate::skill).hasSize(3);
        List<PostingKeywords.Candidate> all = PostingKeywords.candidates(POSTING, "Northwind", "Seattle", 60);
        // Product analytics: once in "other" (1.0) and once in "required" (1.5).
        assertThat(all).filteredOn(PostingKeywords.Candidate::skill).extracting(PostingKeywords.Candidate::phrase)
                .containsExactly("Product analytics", "Design systems", "Figma", "Product design", "SQL", "Cohort analysis",
                        "A/B testing");
        assertThat(all.subList(0, 7)).allMatch(PostingKeywords.Candidate::skill);
        PostingKeywords.Candidate ab = all.stream().filter(c -> c.phrase().equals("A/B testing")).findFirst().orElseThrow();
        assertThat(ab.term()).isEqualTo("a b testing");
        assertThat(ab.key()).isEqualTo("a b testing");
        assertThat(ab.aliases()).contains("experimentation");
    }

    @Test
    void theCompanyNameIsNeverAKeywordEvenWhenItIsASkill() {
        String text = "Requirements\n- Expert in Figma and product analytics\n";
        List<String> keys = phrases(PostingKeywords.candidates(text, "Figma", "San Francisco", 60));
        assertThat(keys).contains("product analytic".replace("analytic", "analytics")).doesNotContain("figma");
        assertThat(keys).noneMatch(k -> k.contains("figma"));
    }

    @Test
    void wordsAreNormalisedTheSameWayOnBothSides() {
        assertThat(PostingKeywords.normalise("Cross-functional  Design Systems")).isEqualTo("cross functional design system");
        assertThat(PostingKeywords.normalise("Companies' processes, analytics & boxes")).isEqualTo("company process analytics box");
        assertThat(PostingKeywords.normalise("A/B tests in C++ and C#")).isEqualTo("a b test in c++ and c#");
        assertThat(PostingKeywords.normalise("You’ll use SQL")).isEqualTo("youll use sql");
    }

    @Test
    void aGenericPhraseRanksBelowASpecificOneGivenTheDocumentFrequencies() {
        String text = """
                Requirements
                - Product analytics
                - Clear communication
                """;
        List<PostingKeywords.Candidate> candidates = PostingKeywords.candidates(text, "Acme", "Remote", 60);
        Map<String, Integer> df = Map.of("product analytics", 40, "clear communication", 7000);
        List<PostingKeywords.Keyword> ranked = PostingKeywords.rank(candidates, df, 8300, 20);
        assertThat(ranked).extracting(PostingKeywords.Keyword::phrase).containsExactly("Product analytics", "clear communication");
        assertThat(ranked).extracting(PostingKeywords.Keyword::kind).containsExactly("skill", "phrase");
        assertThat(ranked.get(0).score()).isEqualTo(1.0);
        assertThat(ranked.get(1).score()).isLessThan(0.3);
        assertThat(ranked).extracting(PostingKeywords.Keyword::section).containsOnly("required");
    }

    @Test
    void requiredAndPreferredSectionsAreBoosted() {
        String text = "Requirements\n- Kotlin\nNice to have\n- Swift\nResponsibilities\n- Golang\n";
        Map<String, Integer> df = Map.of("kotlin", 10, "swift", 10, "golang", 10);
        List<PostingKeywords.Keyword> ranked = PostingKeywords.rank(PostingKeywords.candidates(text, "Acme", "", 60), df, 100, 20);
        assertThat(ranked).extracting(PostingKeywords.Keyword::phrase).containsExactly("Kotlin", "Swift", "Go");
        assertThat(ranked).extracting(PostingKeywords.Keyword::section).containsExactly("required", "preferred", "other");
        assertThat(ranked.get(1).score()).isEqualTo(Math.round(1.2 / 1.5 * 1000) / 1000.0);
    }

    @Test
    void aShorterPhraseInsideALongerOneWithASimilarScoreGivesWay() {
        List<PostingKeywords.Candidate> candidates = List.of(
                new PostingKeywords.Candidate("product analytics", "product analytics", "product analytics", "required", 1.5, false),
                new PostingKeywords.Candidate("analytics", "analytics", "analytics", "required", 1.5, false),
                new PostingKeywords.Candidate("python", "python", "python", "required", 3, false),
                new PostingKeywords.Candidate("python scripting", "python scripting", "python scripting", "required", 1.5, false));
        Map<String, Integer> df = new HashMap<>(Map.of("product analytics", 50, "analytics", 60, "python", 30, "python scripting", 30));
        List<String> ranked = PostingKeywords.rank(candidates, df, 1000, 20).stream().map(PostingKeywords.Keyword::phrase).toList();
        // "analytics" scores about the same as "product analytics": the longer stays. "python" scores twice
        // "python scripting": both stay.
        assertThat(ranked).containsExactly("python", "python scripting", "product analytics");
    }

    @Test
    void theTopIsCappedAndIdfFollowsTheFormula() {
        assertThat(PostingKeywords.idf(8300, 0)).isEqualTo(Math.log(8301.0) + 1);
        assertThat(PostingKeywords.idf(8300, 8300)).isEqualTo(1.0);
        StringBuilder text = new StringBuilder("Requirements\n");
        // All in the vocabulary: phrases outside it would stop at five.
        for (String w : List.of("kotlin", "golang", "rust", "elixir", "haskell", "erlang", "scala", "clojure", "ocaml",
                "fortran", "cobol", "perl", "lua", "zig", "verilog", "vhdl", "matlab", "kafka", "typescript", "php", "ruby",
                "solidity")) {
            text.append("- ").append(w).append('\n');
        }
        assertThat(PostingKeywords.rank(PostingKeywords.candidates(text.toString(), "", "", 60), Map.of(), 100, 20)).hasSize(20);
        StringBuilder phrases = new StringBuilder("Requirements\n- Kotlin\n");
        for (String w : List.of("landing page", "onboarding survey", "checkout flow", "growth surface", "billing ledger",
                "search box", "support inbox")) {
            phrases.append("- ").append(w).append('\n');
        }
        List<PostingKeywords.Keyword> ranked = PostingKeywords.rank(PostingKeywords.candidates(phrases.toString(), "", "", 60),
                Map.of("kotlin", 90), 100, 20);
        assertThat(ranked.get(0).phrase()).isEqualTo("Kotlin");
        assertThat(ranked.subList(1, ranked.size())).hasSize(5).allMatch(k -> k.kind().equals("phrase")
                && k.score() <= ranked.get(0).score());
    }
}
