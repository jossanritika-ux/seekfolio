package design.seekfolio.accounts;

import java.time.Clock;
import java.time.Instant;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Ending an account and taking its data along: {@code DELETE /api/me} marks the signed-in user deleted
 * and ends every session of theirs at once (204; the CSRF header is enforced by {@link CsrfHeaderFilter}),
 * and {@code GET /api/me/export} answers everything stored for them as one JSON document. Both act for the
 * session's user only. A deleted account is purged after {@code purge-after} ({@link AccountPurgeService}).
 * The export holds no token or session hash and nothing of anyone else: the signed-in devices are listed
 * with their browser and times, never with the hash that identifies them.
 */
@RestController
@ConditionalOnWebApplication
@RequestMapping("/api/me")
class AccountLifecycleController {

    private final AccountLifecycleRepository accounts;
    private final StateService state;
    private final SearchRepository searches;
    private final AccountsProperties properties;
    private final Clock clock;

    AccountLifecycleController(AccountLifecycleRepository accounts, StateService state, SearchRepository searches,
            AccountsProperties properties, Clock clock) {
        this.accounts = accounts;
        this.state = state;
        this.searches = searches;
        this.properties = properties;
        this.clock = clock;
    }

    @DeleteMapping
    ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser user) {
        accounts.markDeleted(user.id(), clock.instant());
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, SessionCookies.clear(properties.session().secureCookie()))
                .cacheControl(CacheControl.noStore())
                .build();
    }

    @GetMapping("/export")
    ResponseEntity<ObjectNode> export(@AuthenticationPrincipal AuthenticatedUser user) {
        AccountLifecycleRepository.AccountRow row = accounts.accountOf(user.id()).orElse(null);
        if (row == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore()).build();
        }
        // The same document GET /api/me/state serves (profile, resume, fitRules, saved, applications), plus the rest.
        ObjectNode out = state.state(user.id());
        ObjectNode account = out.putObject("account");
        account.put("email", row.email());
        account.put("emailVerifiedAt", text(row.emailVerifiedAt()));
        account.put("createdAt", text(row.createdAt()));
        account.put("lastSeenAt", text(row.lastSeenAt()));
        account.put("alertFrequency", row.alertFrequency());
        account.put("lastAlertAt", text(row.lastAlertAt()));
        account.put("alertConsentAt", text(row.alertConsentAt()));
        ArrayNode methods = account.putArray("signInMethods");
        row.signInMethods().forEach(methods::add);
        ArrayNode searchList = out.putArray("searches");
        searches.searchesOf(user.id()).forEach(search -> {
            ObjectNode node = searchList.addObject();
            node.put("id", search.id().toString());
            node.put("name", search.name());
            node.set("filters", search.filters().toJson());
            node.put("createdAt", search.createdAt().toString());
        });
        ArrayNode alerted = out.putArray("alertedJobs");
        accounts.alertedJobsOf(user.id()).forEach(alerted::add);
        ArrayNode sessionList = out.putArray("sessions");
        accounts.sessionsOf(user.id()).forEach(session -> {
            ObjectNode node = sessionList.addObject();
            node.put("createdAt", text(session.createdAt()));
            node.put("lastUsedAt", text(session.lastUsedAt()));
            node.put("expiresAt", text(session.expiresAt()));
            node.put("userAgent", session.userAgent());
        });
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"seekfolio-export.json\"")
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(out);
    }

    private static String text(Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
