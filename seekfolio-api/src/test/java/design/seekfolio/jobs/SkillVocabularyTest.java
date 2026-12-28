package design.seekfolio.jobs;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The curated vocabulary ({@link SkillVocabulary}) and what it does to the keywords of
 * {@link PostingKeywords}: skills first, by canonical name, and no sentence fragments.
 */
class SkillVocabularyTest {

    /** Synthetic, after a defense-software posting whose keywords came back as sentence fragments. */
    static final String DEFENSE_POSTING = """
            Software Engineer, Edge AI
            The role
            We deploy specialized models to the tactical edge. You will build safe systems capable of operating in
            complex tactical defense scenarios, and work with operators to make LLM agents useful on edge hardware.
            Our engineers deploy specialized models every week and build safe systems capable of running offline.
            Requirements
            - Strong engineering skills in Python or C++
            - Experience running services on Kubernetes
            - Experience training models with PyTorch
            - Experience integrating sensors and edge hardware
            Preferred
            - Experience building LLM agents
            - Experience with sensor fusion
            Benefits
            - Health insurance and paid time off
            """;

    private static final SkillVocabulary VOCAB = SkillVocabulary.standard();

    private static List<String> found(String line) {
        return VOCAB.find(line, VOCAB.skills()).stream().map(h -> h.skill().name()).toList();
    }

    private static List<PostingKeywords.Keyword> keywordsOf(String text) {
        List<PostingKeywords.Candidate> candidates = PostingKeywords.candidates(text, "Acme", "Remote", 60);
        Map<String, Integer> df = new HashMap<>();
        candidates.forEach(c -> df.put(c.term(), 300));
        return PostingKeywords.rank(candidates, df, 8300, 20);
    }

    @Test
    void theVocabularyIsLargeOrganisedAndHasNoNameTwice() {
        List<SkillVocabulary.Skill> skills = VOCAB.skills();
        assertThat(skills.size()).isBetween(400, 800);
        assertThat(skills).extracting(SkillVocabulary.Skill::category).contains("Languages", "Cloud", "Machine learning and AI",
                "Data science and analytics", "Product management", "Design and UX", "Security", "Testing and quality");
        assertThat(skills).allMatch(s -> !s.category().isEmpty());
        assertThatThrownBy(() -> SkillVocabulary.parse("Kubernetes | k8s\nK8S\n")).hasMessageContaining("twice");
    }

    @Test
    void anAliasIsShownByItsCanonicalName() {
        assertThat(found("Run workloads on k8s and AWS")).containsExactly("Kubernetes", "Amazon Web Services");
        assertThat(found("We use large language models")).containsExactly("LLM");
        SkillVocabulary.Skill k8s = VOCAB.skills().stream().filter(s -> s.name().equals("Kubernetes")).findFirst().orElseThrow();
        assertThat(k8s.aliases()).containsExactly("k8s");
    }

    @Test
    void symbolsMeanThemselves() {
        assertThat(found("Fluent in C++, C# and .NET")).containsExactly("C++", "C#", ".NET");
        assertThat(found("REST APIs in Node.js with CI/CD")).containsExactly("REST APIs", "Node.js", "CI/CD");
        assertThat(found("Shipped a CI / CD pipeline")).containsExactly("CI/CD");
        assertThat(found("Built on ASP.NET")).containsExactly("ASP.NET");
        assertThat(found("Node.js.")).containsExactly("Node.js");
        // "JS" is not in "Node.js", nor "SQL" in "MySQL", nor "Java" in "JavaScript".
        assertThat(found("Node.js, MySQL and JavaScript")).containsExactly("Node.js", "MySQL", "JavaScript");
    }

    @Test
    void aNameThatStartsWithASymbolNeedsTheSymbol() {
        assertThat(found("Built services in .NET")).containsExactly(".NET");
        assertThat(found(".NET Core and .NET")).containsExactly(".NET Core", ".NET");
        // Without the dot it is an ordinary word, and inside a longer name it belongs to that name.
        assertThat(found("Net revenue growth, net of tax")).isEmpty();
        assertThat(found("Grew net revenue")).isEmpty();
        assertThat(found("Shipped on ASP.NET")).containsExactly("ASP.NET");
        assertThat(found("dotnet tooling")).containsExactly(".NET");
    }

    @Test
    void aNameThatEndsWithASymbolIsNotFoundByItsLetters() {
        assertThat(found("Wrote C++ and C# daily")).containsExactly("C++", "C#");
        // "C" alone is the ambiguous name, and this line is no list of languages.
        assertThat(found("Graded C on the C++ exam")).containsExactly("C++");
        assertThat(found("F# and Objective-C")).containsExactly("F#", "Objective-C");
        assertThat(found("The objective was clear")).isEmpty();
        assertThat(found("A cd of ci tooling")).isEmpty();
        assertThat(found("node tooling")).isEmpty();
        assertThat(found("Node.js and nodejs")).containsExactly("Node.js", "Node.js");
    }

    @Test
    void theLongerOfTwoOverlappingNamesWins() {
        assertThat(found("React Native and React")).containsExactly("React Native", "React");
        assertThat(found("Amazon Web Services")).containsExactly("Amazon Web Services");
    }

    @Test
    void shortAmbiguousNamesNeedTheContextOfALanguageList() {
        assertThat(found("Python, Go or Java")).containsExactly("Python", "Go", "Java");
        assertThat(found("Services written in Go, mostly")).containsExactly("Go");
        assertThat(found("Golang microservices")).containsExactly("Go", "Microservices");
        assertThat(found("Experience with Python, R and SQL")).containsExactly("Python", "R", "SQL");
        assertThat(found("C/C++ firmware")).containsExactly("C", "C++", "Firmware");
        // Without that context they are words, not languages.
        assertThat(found("Ready to go? Go build with React")).containsExactly("React");
        assertThat(found("R&D in React, and a go-to-market plan")).containsExactly("React", "Product launches");
        assertThat(found("Grade C, Plan B")).isEmpty();
        assertThat(found("Rust is our language")).containsExactly("Rust");
    }

    @Test
    void caseMattersForNamesThatAreAlsoWords() {
        assertThat(found("Spark, Swift and Excel")).containsExactly("Apache Spark", "Swift", "Excel");
        assertThat(found("spark joy, swift delivery, excel at writing")).isEmpty();
    }

    @Test
    void theDefensePostingGivesSkillsNotSentenceFragments() {
        List<PostingKeywords.Keyword> keywords = keywordsOf(DEFENSE_POSTING);
        List<String> phrases = keywords.stream().map(PostingKeywords.Keyword::phrase).toList();
        System.out.println("defense posting keywords: " + keywords);
        assertThat(phrases.subList(0, 6)).contains("Python", "C++", "Kubernetes", "PyTorch", "LLM");
        assertThat(phrases).doesNotContain("safe system capable", "complex tactical defense", "deploy specialized model",
                "safe system", "specialized model", "tactical defense");
        assertThat(phrases).noneMatch(p -> p.startsWith("deploy") || p.startsWith("build") || p.startsWith("work")
                || p.startsWith("run") || p.startsWith("train") || p.startsWith("integrat") || p.startsWith("complex"));
        // Skills come first; a phrase is never above a skill, and there are at most five.
        int firstPhrase = keywords.stream().map(PostingKeywords.Keyword::kind).toList().indexOf("phrase");
        assertThat(keywords.subList(0, firstPhrase)).allMatch(k -> k.kind().equals("skill"));
        assertThat(keywords.subList(firstPhrase, keywords.size())).allMatch(k -> k.kind().equals("phrase")).hasSizeLessThanOrEqualTo(5);
        assertThat(phrases).contains("edge hardware");
        // "LLM agents" leaves the word "agent", and the posting says "models" and "systems" over and over:
        // on their own, outside the vocabulary, none of them is a keyword.
        assertThat(phrases).doesNotContain("agent", "model", "system", "hardware", "operator", "engineering");
        assertThat(keywords).filteredOn(k -> k.kind().equals("phrase"))
                .allMatch(k -> k.phrase().split(" ").length >= 2);
    }

    @Test
    void aDesignPostingStillGetsItsDesignSkills() {
        String text = """
                What you'll do
                - Shape the design systems that every team builds on
                - Run user research and usability testing with customers
                Requirements
                - Expert in Figma and prototyping
                - Experience with interaction design and wireframes
                """;
        List<String> phrases = keywordsOf(text).stream().map(PostingKeywords.Keyword::phrase).toList();
        assertThat(phrases).contains("Figma", "Design systems", "User research", "Prototyping", "Usability testing",
                "Interaction design", "Wireframing");
        assertThat(phrases).noneMatch(p -> p.startsWith("shape") || p.startsWith("run"));
    }

    @Test
    void aSkillSendsItsAliasesAndAPhraseNone() {
        List<PostingKeywords.Keyword> keywords = keywordsOf("Requirements\n- Kubernetes and k8s operators\n- Pricing page\n");
        PostingKeywords.Keyword k8s = keywords.stream().filter(k -> k.phrase().equals("Kubernetes")).findFirst().orElseThrow();
        assertThat(k8s.kind()).isEqualTo("skill");
        assertThat(k8s.aliases()).containsExactly("k8s");
        assertThat(keywords).filteredOn(k -> k.kind().equals("phrase")).allMatch(k -> k.aliases().isEmpty());
    }

    @Test
    void theNounPhraseFilterRejectsFragments() {
        for (String bad : List.of("safe system capable", "complex tactical defense", "deploy specialized model",
                "specialized model", "building service", "created tool", "highly scalable", "drive outcome", "training model",
                "system reliable", "running")) {
            assertThat(PostingKeywords.nounPhrase(List.of(bad.split(" ")))).as(bad).isFalse();
        }
        for (String good : List.of("edge hardware", "checkout funnel", "growth surface", "clear communication", "pricing page")) {
            assertThat(PostingKeywords.nounPhrase(List.of(good.split(" ")))).as(good).isTrue();
        }
        assertThat(PostingKeywords.nounPhrase(List.of("a", "b", "c", "d"))).isFalse();
        // One word is never a phrase: a generic noun outside the vocabulary says nothing about the posting.
        for (String one : List.of("agent", "page", "communication", "surface", "model", "hardware")) {
            assertThat(PostingKeywords.nounPhrase(List.of(one))).as(one).isFalse();
        }
        assertThat(PostingKeywords.nounPhrase(List.of())).isFalse();
    }

    @Test
    void aPhraseOnceInRunningTextIsNotAKeywordButOnceInARequirementIs() {
        String text = "About the role\nOwn the checkout funnel.\nRequirements\n- An onboarding survey you shipped\n";
        List<String> keys = PostingKeywords.candidates(text, "Acme", "", 60).stream().map(PostingKeywords.Candidate::key).toList();
        assertThat(keys).contains("onboarding survey").doesNotContain("checkout funnel");
        String twice = "Own the checkout funnel.\nThe checkout funnel is yours.\n";
        assertThat(PostingKeywords.candidates(twice, "Acme", "", 60)).extracting(PostingKeywords.Candidate::key)
                .contains("checkout funnel");
    }
}
