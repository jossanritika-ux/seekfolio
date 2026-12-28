package design.seekfolio.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class CustomSkillsTest {

    private static boolean names(String skill, String text) {
        return CustomSkills.pattern(skill).matcher(text).find();
    }

    @Test
    void aSkillIsAWholeWordOrPhraseInAnyCase() {
        assertThat(names("R", "Experience with R and Python")).isTrue();
        assertThat(names("R", "We use React and Redux")).isFalse();
        assertThat(names("r", "statistics (R)")).isTrue();
        assertThat(names("Go", "Golang, Google")).isFalse();
        assertThat(names("Service design", "strong SERVICE   DESIGN skills")).isTrue();
        assertThat(names("Service design", "service designer")).isFalse();
    }

    @Test
    void specialCharactersAreLiteral() {
        assertThat(names("C++", "Modern C++ and Rust")).isTrue();
        assertThat(names("C++", "C and C#")).isFalse();
        assertThat(names("Node.js", "Node.js, TypeScript")).isTrue();
        assertThat(names("Node.js", "Nodexjs")).isFalse();
        assertThat(names("C#", "C# / .NET")).isTrue();
        assertThat(names("a.*b", "a anything b")).isFalse();
        assertThat(names("50%_off", "a 50%_off sale")).isTrue();
    }

    @Test
    void thePostgresFormEscapesEveryNonWordCharacterAndTheLikeFormItsWildcards() {
        assertThat(CustomSkills.postgresRegex("C++")).isEqualTo("(^|[^[:alnum:]_])C\\+\\+($|[^[:alnum:]_])");
        assertThat(CustomSkills.postgresRegex("Node.js")).isEqualTo("(^|[^[:alnum:]_])Node\\.js($|[^[:alnum:]_])");
        assertThat(CustomSkills.postgresRegex("user  research")).contains("user\\s+research");
        assertThat(CustomSkills.likePattern("100%_sure")).isEqualTo("%100\\%\\_sure%");
        assertThat(CustomSkills.likePattern("a\\b")).isEqualTo("%a\\\\b%");
        assertThat(CustomSkills.likePattern("user research")).isEqualTo("%research%");
    }

    @Test
    void atMostFiveSkillsOfAtMostSixtyCharacters() {
        CustomSkills.check(null);
        CustomSkills.check(List.of("a", "b", "c", "d", "e"));
        CustomSkills.check(List.of("x".repeat(60)));
        assertThatThrownBy(() -> CustomSkills.check(List.of("a", "b", "c", "d", "e", "f")))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("400");
        assertThatThrownBy(() -> CustomSkills.check(List.of("x".repeat(61))))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> CustomSkills.check(Collections.nCopies(6, "Figma")))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void builtInNamesAreFoundInAnyCase() {
        assertThat(JobSignals.builtInSkill("figma")).isEqualTo("Figma");
        assertThat(JobSignals.builtInSkill(" Accessibility (WCAG) ")).isEqualTo("Accessibility (WCAG)");
        assertThat(JobSignals.builtInSkill("Kotlin")).isNull();
    }
}
