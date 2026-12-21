package design.seekfolio.accounts;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import design.seekfolio.shared.CrawlRequests;
import design.seekfolio.shared.CrawlRequests.Progress;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/me/crawl-status}: how the signed-in user's latest emergency crawl request is going, read
 * through {@link CrawlRequests} only. Always about the caller: there is no way to name another user. With no
 * request the answer is {@code {"status":"NONE"}}; otherwise the state, how many boards were planned and done,
 * and the boards that were read (company, logo domain, jobs found). An anonymous request is a 401 from the
 * security chain.
 */
@RestController
@ConditionalOnWebApplication
@RequestMapping("/api/me/crawl-status")
class CrawlStatusController {

    private final CrawlRequests requests;

    CrawlStatusController(CrawlRequests requests) {
        this.requests = requests;
    }

    @GetMapping
    ResponseEntity<Map<String, Object>> status(@AuthenticationPrincipal AuthenticatedUser user) {
        Map<String, Object> body = new LinkedHashMap<>();
        Progress progress = requests.progressOf(user.id().value()).orElse(null);
        if (progress == null) {
            body.put("status", "NONE");
        } else {
            body.put("status", progress.state().name());
            body.put("boardsPlanned", progress.boardsPlanned());
            body.put("boardsDone", progress.boardsDone());
            List<Map<String, Object>> boards = progress.boards().stream().map(board -> {
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("company", board.company());
                one.put("logoDomain", board.logoDomain());
                one.put("jobsFound", board.jobsFound());
                return one;
            }).toList();
            body.put("boards", boards);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
