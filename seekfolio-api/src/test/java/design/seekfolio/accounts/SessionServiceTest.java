package design.seekfolio.accounts;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SessionServiceTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-20T10:00:00Z"));
    private final FakeUserRepository repository = new FakeUserRepository();
    private SessionService service;
    private UserId ann;

    @BeforeEach
    void setUp() {
        AccountsProperties properties = new AccountsProperties(null,
                new AccountsProperties.Session(Duration.ofDays(30), false), null, false, null, null);
        service = new SessionService(repository, properties, clock);
        ann = repository.findOrCreateVerifiedUser("ann@example.com", clock.instant()).orElseThrow();
    }

    @Test
    void aCreatedSessionResolvesToItsUserAndEveryCookieIsNew() {
        SessionService.SessionCookie first = service.create(ann, "agent");
        SessionService.SessionCookie second = service.create(ann, "agent");

        assertThat(first.value()).isNotEqualTo(second.value());
        assertThat(first.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofDays(30)));
        Optional<AuthenticatedUser> user = service.resolve(first.value());
        assertThat(user).isPresent();
        assertThat(user.get().id()).isEqualTo(ann);
        assertThat(user.get().email()).isEqualTo("ann@example.com");
    }

    @Test
    void useSlidesTheExpiryAndDisuseEndsTheSession() {
        SessionService.SessionCookie session = service.create(ann, "agent");

        clock.advance(Duration.ofDays(20));
        assertThat(service.resolve(session.value())).as("day 20").isPresent();
        clock.advance(Duration.ofDays(20));
        assertThat(service.resolve(session.value())).as("day 40, used on day 20").isPresent();
        clock.advance(Duration.ofDays(30));
        assertThat(service.resolve(session.value())).as("30 days unused").isEmpty();
    }

    @Test
    void anUnknownMalformedOrAlteredCookieDoesNotResolve() {
        SessionService.SessionCookie session = service.create(ann, "agent");
        String altered = (session.value().charAt(0) == 'A' ? "B" : "A") + session.value().substring(1);

        assertThat(service.resolve(altered)).isEmpty();
        assertThat(service.resolve(null)).isEmpty();
        assertThat(service.resolve("")).isEmpty();
        assertThat(service.resolve(UUID.randomUUID().toString())).isEmpty();
    }

    @Test
    void revokeEndsOnlyThatSession() {
        SessionService.SessionCookie one = service.create(ann, "agent");
        SessionService.SessionCookie two = service.create(ann, "agent");

        service.revoke(one.value());

        assertThat(service.resolve(one.value())).isEmpty();
        assertThat(service.resolve(two.value())).isPresent();
    }

    @Test
    void revokeAllEndsEverySessionOfTheUserAndNobodyElses() {
        UserId bob = repository.findOrCreateVerifiedUser("bob@example.com", clock.instant()).orElseThrow();
        SessionService.SessionCookie one = service.create(ann, "agent");
        SessionService.SessionCookie two = service.create(ann, "agent");
        SessionService.SessionCookie bobs = service.create(bob, "agent");

        service.revokeAll(ann);

        assertThat(service.resolve(one.value())).isEmpty();
        assertThat(service.resolve(two.value())).isEmpty();
        assertThat(service.resolve(bobs.value())).isPresent();
    }

    @Test
    void aDeletedUsersSessionNoLongerResolves() {
        SessionService.SessionCookie session = service.create(ann, "agent");

        repository.markDeleted(ann);

        assertThat(service.resolve(session.value())).isEmpty();
    }

    @Test
    void theCsrfValueIsStablePerSessionDifferentBetweenSessionsAndNotTheStoredHash() {
        SessionService.SessionCookie one = service.create(ann, "agent");
        SessionService.SessionCookie two = service.create(ann, "agent");

        assertThat(SessionService.csrfToken(one.value())).isEqualTo(SessionService.csrfToken(one.value()));
        assertThat(SessionService.csrfToken(one.value())).isNotEqualTo(SessionService.csrfToken(two.value()));
        assertThat(SessionService.csrfToken(one.value())).isNotEqualTo(one.value());
        assertThat(TokenHasher.constantTimeEquals(TokenHasher.hash(one.value()),
                Base64.getUrlDecoder().decode(SessionService.csrfToken(one.value())))).isFalse();
    }

    @Test
    void thePrintedFormOfASessionCookieHasNoValue() {
        SessionService.SessionCookie session = service.create(ann, "agent");

        assertThat(session.toString()).doesNotContain(session.value());
    }
}
