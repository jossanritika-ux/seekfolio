package design.seekfolio.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import design.seekfolio.jobs.JobResponse.Item;
import design.seekfolio.jobs.JobSearch.Query;
import design.seekfolio.jobs.JobSearch.Rules;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class JobSearchTest {

    private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");

    private static Item item(String id, String title, String country, String posted, Integer years, BigDecimal max) {
        return new Item(id, "Acme", title, "Remote", "", false, country,
                country == null ? List.of() : List.of(country), List.of(), posted, "INSTANT", "",
                new JobSignals(years, List.of("Figma"), null),
                max == null ? null : new JobResponse.LegacySalary(max, max), null, null);
    }

    private static Query query(List<String> titles, String country, String sort, Integer page, Rules rules) {
        return new Query(titles, null, country, null, null, sort, page, null, null, null, rules);
    }

    private static List<String> ids(JobSearch.Result result) {
        return result.jobs().stream().map(Item::id).toList();
    }

    @Test
    void pagesAreTenNewestFirstAndAPageBeyondTheEndIsTheLast() {
        List<Item> items = IntStream.range(0, 45)
                .mapToObj(i -> item("j" + i, "Designer", "US", NOW.minusSeconds(i).toString(), null, null)).toList();

        JobSearch.Result first = JobSearch.run(items, query(null, null, null, null, null), NOW);
        JobSearch.Result beyond = JobSearch.run(items, query(null, null, null, 9, null), NOW);

        assertThat(first.total()).isEqualTo(45);
        assertThat(ids(first)).hasSize(10).startsWith("j0", "j1");
        assertThat(beyond.page()).isEqualTo(5);
        assertThat(ids(beyond)).containsExactly("j40", "j41", "j42", "j43", "j44");
    }

    @Test
    void titleAndCountryFilterAsThePageDoes() {
        List<Item> items = List.of(item("a", "Software Development Engineer", "US", "2026-12-01", null, null),
                item("b", "Software Engineer", "IN", "2026-12-01", null, null),
                item("c", "Product Designer", "US", "2026-12-01", null, null),
                item("d", "Software Engineer", null, "2026-12-01", null, null));

        assertThat(ids(JobSearch.run(items, query(List.of("Software Engineer"), "us", null, null, null), NOW)))
                .containsExactly("a");
    }

    @Test
    void mostRulesFitComesFirst() {
        List<Item> items = List.of(item("miss", "Senior Designer", "US", NOW.toString(), 9, BigDecimal.valueOf(1)),
                item("fit", "Senior Designer", "US", "2026-01-01", 3, BigDecimal.valueOf(200_000)));
        Rules rules = new Rules("Senior", 5, "Remote only", 100_000, List.of("Figma"), false);

        assertThat(ids(JobSearch.run(items, query(null, null, "fit", null, rules), NOW)))
                .containsExactly("fit", "miss");
    }

    @Test
    void hiddenAndOldPostingsAreLeftOut() {
        List<Item> items = List.of(item("new", "Designer", "US", NOW.minusSeconds(60).toString(), null, null),
                item("old", "Designer", "US", NOW.minusSeconds(3 * 86_400).toString(), null, null),
                item("hidden", "Designer", "US", NOW.toString(), null, null),
                item("dateOnly", "Designer", "US", "2026-12-27", null, null));
        Query query = new Query(null, null, null, null, null, null, null, null, 24, List.of("hidden"), null);

        assertThat(ids(JobSearch.run(items, query, NOW))).containsExactly("new");
    }

    @Test
    void aCustomSkillFitsThePostingsTheIndexNamesAndBuiltInSkillsStillReadTheSignals() {
        List<Item> items = List.of(item("old-kotlin", "Designer", "US", "2026-01-01", null, null),
                item("new-none", "Designer", "US", NOW.toString(), null, null));
        Map<String, Set<String>> named = Map.of("Kotlin", Set.of("old-kotlin"));
        CustomSkills.Index index = named::get;
        Rules rules = new Rules("Senior", 5, "Remote only", null, List.of("figma", "Kotlin"), false);

        assertThat(ids(JobSearch.run(items, query(null, null, "fit", null, rules), NOW, index)))
                .containsExactly("old-kotlin", "new-none");
        // Without the index the skill is not stated anywhere: newest first, as before.
        assertThat(ids(JobSearch.run(items, query(null, null, "fit", null, rules), NOW, CustomSkills.NONE)))
                .containsExactly("new-none", "old-kotlin");
    }

    @Test
    void moreThanFiveSkillsIsA400() {
        Rules rules = new Rules("Senior", 5, "Remote only", null, List.of("a", "b", "c", "d", "e", "f"), false);
        assertThatThrownBy(() -> JobSearch.run(List.of(), query(null, null, "newest", null, rules), NOW))
                .isInstanceOf(ResponseStatusException.class);
    }
}
