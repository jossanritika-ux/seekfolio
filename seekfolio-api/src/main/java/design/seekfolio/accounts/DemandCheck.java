package design.seekfolio.accounts;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import design.seekfolio.accounts.SavedSearch.Filters;
import design.seekfolio.jobs.JobRepository;
import design.seekfolio.shared.CrawlRequests;
import design.seekfolio.shared.CrawlRequests.Demand;
import design.seekfolio.shared.JacksonConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;

/**
 * After a user's fit rules are saved and confirmed, asks for an emergency crawl when fewer than
 * {@code seekfolio.crawl.emergency.min-matches} (5) open stored jobs match their titles and places, using
 * {@link AlertMatcher}: one definition of a match. Nothing is asked for when the rules are not confirmed,
 * name no title, are in an unknown shape, or the user's latest request was for the same titles and places and is
 * still open or ended less than a day ago (a change of salary or level is not a new demand; a day on, the
 * user may ask again). The crawl itself runs in the crawler process; this
 * only enqueues. With {@code seekfolio.crawl.emergency.enabled} off (production) a request would be dropped, so
 * nothing is read at all. The count reads only postings whose title can match, without their text
 * ({@link JobRepository#visitOpenTitled}), and stops at the minimum. A failure here never fails the save. Logs hold counts and exception classes, never a title
 * or a place.
 */
@Service
@ConditionalOnWebApplication
class DemandCheck {

    private static final Logger LOG = LoggerFactory.getLogger(DemandCheck.class);

    private final StateRepository state;
    private final JobRepository jobs;
    private final AlertMatcher matcher;
    private final CrawlRequests requests;
    private final Clock clock;
    private final int minMatches;
    private final boolean enabled;
    private final ObjectMapper mapper = JacksonConfig.hardenedMapper();

    DemandCheck(StateRepository state, JobRepository jobs, AlertMatcher matcher, CrawlRequests requests, Clock clock,
            @Value("${seekfolio.crawl.emergency.min-matches:5}") int minMatches,
            @Value("${seekfolio.crawl.emergency.enabled:true}") boolean enabled) {
        this.state = state;
        this.jobs = jobs;
        this.matcher = matcher;
        this.requests = requests;
        this.clock = clock;
        this.minMatches = minMatches;
        this.enabled = enabled;
    }

    void afterSave(UserId user, boolean confirmed) {
        if (!confirmed || !enabled) {
            return;
        }
        try {
            check(user);
        } catch (UnreadableFitRulesException e) {
            LOG.warn("emergency crawl not requested: {}", e.getClass().getSimpleName());
        } catch (RuntimeException e) {
            LOG.warn("emergency crawl check failed: {}", e.getClass().getSimpleName());
        }
    }

    private void check(UserId user) {
        JsonNode rules = state.findFitRules(user).map(stored -> parse(stored.json())).orElse(null);
        Demand demand = FitDemand.from(rules);
        if (demand.titles().isEmpty()) {
            return;
        }
        String fingerprint = demand.fingerprint();
        Instant now = clock.instant();
        if (requests.statusOf(user.value())
                .filter(status -> fingerprint.equals(status.fingerprint()) && status.blocksRepeat(now)).isPresent()) {
            return;
        }
        SavedSearch search = new SavedSearch(null, "demand", filters(demand), Instant.EPOCH);
        int[] matching = {0};
        jobs.visitOpenTitled(AlertMatcher.titleWords(search.filters().titles()),
                job -> !matcher.matches(search, job) || ++matching[0] < minMatches);
        if (matching[0] < minMatches) {
            requests.enqueue(user.value(), demand);
            LOG.info("emergency crawl requested: matches={} titles={} places={}", matching[0], demand.titles().size(),
                    demand.places().size());
        }
    }

    private static Filters filters(Demand demand) {
        List<String> countries = demand.places().stream().map(p -> p.country()).toList();
        List<String> regions = demand.places().stream().map(p -> p.region()).filter(r -> r != null).toList();
        List<String> cities = demand.places().stream().map(p -> p.city()).filter(c -> c != null).toList();
        return new Filters(List.copyOf(demand.titles()), List.of(), countries, regions, cities, null, null);
    }

    private JsonNode parse(String json) {
        try {
            return mapper.readTree(json);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new UnreadableFitRulesException();
        }
    }
}
