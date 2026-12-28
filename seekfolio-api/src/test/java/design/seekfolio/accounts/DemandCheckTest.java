package design.seekfolio.accounts;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import design.seekfolio.jobs.Job;
import design.seekfolio.jobs.JobRepository;
import design.seekfolio.shared.CrawlRequests;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * What {@link DemandCheck} reads: nothing when the emergency crawl is off, and when it is on only the postings whose
 * title can match, without their text ({@link JobRepository#visitOpenTitled}), never every open posting.
 */
class DemandCheckTest {

    private static final String RULES = "{\"titles\":{\"Product Designer\":true,\"Software Engineer\":true},"
            + "\"country\":\"US\",\"region\":\"\",\"city\":\"\"}";
    private static final UserId ANN = new UserId(UUID.fromString("00000000-0000-0000-0000-00000000000a"));

    private final StateRepository state = mock(StateRepository.class);
    private final JobRepository jobs = mock(JobRepository.class);
    private final CrawlRequests requests = mock(CrawlRequests.class);
    private final AlertMatcher matcher = new AlertMatcher((family, title) -> false);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-27T10:00:00Z"), ZoneOffset.UTC);

    private DemandCheck check(boolean enabled) {
        when(state.findFitRules(ANN)).thenReturn(Optional.of(new StateRepository.FitRules(1, RULES, true)));
        when(requests.statusOf(any())).thenReturn(Optional.empty());
        return new DemandCheck(state, jobs, matcher, requests, clock, 5, enabled);
    }

    /** The store hands these postings to the visitor, as the database would after its title prefilter. */
    private List<List<String>> stored(Job... open) {
        List<List<String>> asked = new ArrayList<>();
        doAnswer(invocation -> {
            asked.add(invocation.getArgument(0));
            Predicate<Job> visitor = invocation.getArgument(1);
            for (Job job : open) {
                if (!visitor.test(job)) {
                    break;
                }
            }
            return null;
        }).when(jobs).visitOpenTitled(anyList(), any());
        return asked;
    }

    @Test
    void anEmergencyCrawlThatIsOffReadsNothingAndQueuesNothing() {
        check(false).afterSave(ANN, true);

        verifyNoInteractions(jobs, requests);
        verify(state, never()).findFitRules(any());
    }

    @Test
    void theCountReadsOnlyTitledPostingsAndNeverEveryOpenPostingWithItsText() {
        List<List<String>> asked = stored(AlertJobs.job().id("a").title("Senior Product Designer").build());

        check(true).afterSave(ANN, true);

        verify(jobs, never()).findAllOpen();
        // One query, for those title words and nothing else. Their order is deliberately not asserted:
        // Demand keeps its titles in a Set.copyOf, whose iteration order a per-run salt changes, so
        // pinning the order made this test fail on about half of all runs.
        assertThat(asked).hasSize(1);
        assertThat(asked.getFirst()).containsExactlyInAnyOrder("product designer", "software");
        verify(requests).enqueue(any(), any());
    }

    @Test
    void theCountStopsAtTheMinimumAndThenAsksForNothing() {
        List<Job> five = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            five.add(AlertJobs.job().id("gh-acme-" + i).title("Product Designer " + i).build());
        }
        int[] seen = {0};
        doAnswer(invocation -> {
            Predicate<Job> visitor = invocation.getArgument(1);
            for (Job job : five) {
                seen[0]++;
                if (!visitor.test(job)) {
                    break;
                }
            }
            return null;
        }).when(jobs).visitOpenTitled(anyList(), any());

        check(true).afterSave(ANN, true);

        assertThat(seen[0]).as("stops at the fifth match").isEqualTo(5);
        verify(requests, never()).enqueue(any(), any());
    }

    @Test
    void aTitledPostingElsewhereDoesNotCount() {
        stored(AlertJobs.job().id("de").title("Product Designer").places("DE", new design.seekfolio.jobs.Place("DE", "Berlin", "Berlin")).build());

        check(true).afterSave(ANN, true);

        verify(requests).enqueue(any(), any());
    }

    @Test
    void titleWordsAreWhatEveryMatchingTitleContains() {
        assertThat(AlertMatcher.titleWords(List.of("Software Engineer", "Manager", "UX Designer", "ux designer")))
                .containsExactly("software", "manager", "ux designer");
        List<String> titles = List.of("Software Engineer", "Manager", "UX Designer");
        SavedSearch search = new SavedSearch(null, "s", new SavedSearch.Filters(titles, List.of(), List.of(),
                List.of(), List.of(), null, null), Instant.EPOCH);
        for (String title : List.of("Senior Software Developer", "Engineering Manager", "Lead UX Designer",
                "Software Platform Engineer", "MANAGER, Design")) {
            Job job = AlertJobs.job().title(title).build();
            assertThat(matcher.matches(search, job)).as(title).isTrue();
            String lower = title.toLowerCase(java.util.Locale.ROOT);
            assertThat(AlertMatcher.titleWords(titles).stream().anyMatch(lower::contains)).as(title).isTrue();
        }
    }
}
