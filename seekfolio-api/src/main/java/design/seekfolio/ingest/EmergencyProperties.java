package design.seekfolio.ingest;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code seekfolio.crawl.emergency.*} in application.yml: the limits of the emergency crawl. Every one has a
 * default, so a missing key never means "unlimited".
 *
 * @param enabled       off: no request is queued and the worker takes none
 * @param maxBoards     boards fetched for one request, at most
 * @param perUserPerDay requests one user may queue in 24 hours
 * @param perHourBoards boards fetched by all requests together in one hour; a request waits when it is used up
 * @param pollInterval  pause between two looks at the queue
 * @param staleAfter    a request running longer than this is taken to be left by a worker that died, and fails
 */
@ConfigurationProperties("seekfolio.crawl.emergency")
public record EmergencyProperties(@DefaultValue("true") boolean enabled, @DefaultValue("25") int maxBoards,
        @DefaultValue("3") int perUserPerDay, @DefaultValue("200") int perHourBoards,
        @DefaultValue("PT5S") Duration pollInterval, @DefaultValue("PT1H") Duration staleAfter) {

    public EmergencyProperties {
        maxBoards = Math.max(1, maxBoards);
        perUserPerDay = Math.max(0, perUserPerDay);
        perHourBoards = Math.max(0, perHourBoards);
    }
}
