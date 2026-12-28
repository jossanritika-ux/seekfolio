package design.seekfolio.accounts;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;

/**
 * Emailed sign-in links. {@link #request} stores only the hash of a fresh token and mails the link;
 * {@link #consume} spends a token once. Asking for a link looks the same to the caller whether or not
 * the address has an account and whether or not a mail went out, so the answer tells nobody which
 * addresses are registered.
 */
@Service
@ConditionalOnWebApplication
class LoginTokenService {

    private static final Logger LOG = LoggerFactory.getLogger(LoginTokenService.class);
    /** The window the per-address and per-client limits count over. */
    static final Duration WINDOW = Duration.ofHours(1);

    private final UserRepository users;
    private final Mailer mailer;
    private final AccountsProperties properties;
    private final Clock clock;

    LoginTokenService(UserRepository users, Mailer mailer, AccountsProperties properties, Clock clock) {
        this.users = users;
        this.mailer = mailer;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Mails a sign-in link to {@code email} (already lower-case and valid) unless this address or this
     * client has asked for its share in the last hour; then nothing is stored or sent. Returns normally
     * either way, and also when the mail cannot be sent.
     */
    void request(String email, String requestedFrom) {
        Instant now = clock.instant();
        Duration lifetime = properties.links().lifetime();
        String token = TokenHasher.newToken();
        boolean stored = users.insertLoginTokenWithinLimits(UUID.randomUUID(), email, TokenHasher.hash(token),
                now.plus(lifetime), requestedFrom, now.minus(WINDOW).plus(lifetime),
                properties.links().perAddressPerHour(), properties.links().perIpPerHour());
        if (!stored) {
            LOG.info("sign-in link not sent: limit reached");
            return;
        }
        String link = properties.publicBaseUrl() + "/api/auth/email/verify?token=" + token;
        String body = "Open this link to sign in to SeekFolio. It shows you a page with one button;"
                + " nothing is signed in until you press it. The link works once, for "
                + lifetime.toMinutes() + " minutes:\n\n" + link + "\n\n"
                + "If you did not ask for it, ignore this message; nothing happens.\n";
        try {
            mailer.send(new Mailer.MailMessage(email, "Your SeekFolio sign-in link", body, Map.of(),
                    SignInEmail.html(properties.publicBaseUrl(), link, lifetime.toMinutes())));
        } catch (RuntimeException e) {
            // Not an answer to the caller: it would tell them which addresses mail can reach.
            LOG.warn("sign-in link not sent: mailer failed ({})", e.getClass().getSimpleName());
        }
    }

    /**
     * The masked address a live token was issued for ({@code a•••@example.com}), for the confirm page to
     * name. A read, not a spend: the token stays good for its one use and its expiry does not move. Empty
     * when the token is malformed, unknown, used or expired — one answer for all four, so a confirm page
     * cannot be used to tell them apart. The whole address never leaves this method.
     */
    Optional<String> maskedAddressFor(String token) {
        if (!TokenHasher.looksLikeToken(token)) {
            return Optional.empty();
        }
        return users.peekLoginToken(TokenHasher.hash(token), clock.instant()).map(SignInConfirmPage::mask);
    }

    /** How long an emailed link lasts, for the confirm page to say. */
    Duration lifetime() {
        return properties.links().lifetime();
    }

    /**
     * Spends the token. Empty when it is malformed, unknown, already used, expired, or its account is
     * being deleted; otherwise the user, created now if the address is new.
     */
    Optional<UserId> consume(String token) {
        if (!TokenHasher.looksLikeToken(token)) {
            return Optional.empty();
        }
        return users.redeemLoginToken(TokenHasher.hash(token), clock.instant());
    }
}
