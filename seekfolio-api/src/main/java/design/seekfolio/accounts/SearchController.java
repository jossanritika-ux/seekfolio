package design.seekfolio.accounts;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import design.seekfolio.accounts.SavedSearch.NewSearch;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The searches a signed-in user keeps for their alert emails: {@code GET /api/me/searches},
 * {@code POST /api/me/searches} ({@code {"name", "filters"}}, at most 20 per user) and
 * {@code DELETE /api/me/searches/{id}}. The user is always the session's. A search that is not the
 * caller's answers {@code 404 {"error":"not_found"}}, the same as one that does not exist. The body is
 * read here with a 64 KB cap and checked by {@link SearchValidator}; a refusal names a fixed code and never
 * echoes the content. The CSRF header is enforced by {@link CsrfHeaderFilter} before a request gets here.
 */
@RestController
@ConditionalOnWebApplication
@RequestMapping("/api/me/searches")
class SearchController {

    private static final ResponseEntity<Map<String, String>> NOT_FOUND = json(HttpStatus.NOT_FOUND, Map.of("error", "not_found"));

    private final SearchRepository searches;
    private final SearchValidator validator = new SearchValidator();
    private final Clock clock;

    SearchController(SearchRepository searches, Clock clock) {
        this.searches = searches;
        this.clock = clock;
    }

    @GetMapping
    ResponseEntity<JsonNode> list(@AuthenticationPrincipal AuthenticatedUser user) {
        ArrayNode all = JsonNodeFactory.instance.arrayNode();
        searches.searchesOf(user.id()).forEach(search -> all.add(describe(search)));
        return json(HttpStatus.OK, all);
    }

    @PostMapping
    ResponseEntity<?> add(@AuthenticationPrincipal AuthenticatedUser user, HttpServletRequest request) throws IOException {
        NewSearch input = validator.newSearch(validator.readBody(request.getInputStream()));
        return searches.addWithinLimit(user.id(), UUID.randomUUID(), input.name(), input.filters(), clock.instant(),
                        SearchValidator.MAX_SEARCHES)
                .<ResponseEntity<?>>map(saved -> json(HttpStatus.CREATED, describe(saved)))
                .orElseGet(() -> json(HttpStatus.CONFLICT, Map.of("error", "limit_reached")));
    }

    @DeleteMapping("/{id}")
    ResponseEntity<?> delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id) {
        boolean removed = SearchValidator.searchId(id).map(uuid -> searches.delete(user.id(), uuid)).orElse(false);
        if (!removed) {
            return NOT_FOUND;
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler(StateValidator.Rejected.class)
    ResponseEntity<Map<String, String>> rejected(StateValidator.Rejected e) {
        return json(HttpStatus.valueOf(e.status()), Map.of("error", e.code()));
    }

    private static ObjectNode describe(SavedSearch search) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("id", search.id().toString());
        node.put("name", search.name());
        node.set("filters", search.filters().toJson());
        node.put("createdAt", search.createdAt().toString());
        return node;
    }

    private static <T> ResponseEntity<T> json(HttpStatus status, T body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
