package design.seekfolio.accounts;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

/**
 * The signed token in an alert email's unsubscribe link. Nothing is stored: the token is the user's id and
 * an expiry, signed with HMAC-SHA256 under the key {@code seekfolio.accounts.alerts.unsubscribe-secret}, so
 * it works without a session (it is opened from a mail client) and cannot be made for anyone else's id
 * without the key. It lasts 180 days: long enough for a mail that sits in an inbox, short enough that a
 * forwarded one stops working. A token that is malformed, has a wrong signature or has expired is refused
 * the same way, with no reason given. Not web-only: the crawl process makes the tokens.
 */
@Component
class UnsubscribeTokens {

    static final Duration LIFETIME = Duration.ofDays(180);

    private static final int MAX_LENGTH = 120;
    private static final int PAYLOAD_BYTES = 24;
    private static final byte[] DOMAIN = "seekfolio-unsubscribe-v1".getBytes(StandardCharsets.UTF_8);
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final SecretKeySpec key;
    private final Clock clock;

    UnsubscribeTokens(AccountsProperties properties, Clock clock) {
        this.key = new SecretKeySpec(properties.alerts().signingKey().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.clock = clock;
    }

    /** A token for this user that works from now until {@link #LIFETIME} has passed. */
    String issue(UserId user) {
        byte[] payload = ByteBuffer.allocate(PAYLOAD_BYTES)
                .putLong(user.value().getMostSignificantBits())
                .putLong(user.value().getLeastSignificantBits())
                .putLong(clock.instant().plus(LIFETIME).getEpochSecond())
                .array();
        return ENCODER.encodeToString(payload) + "." + ENCODER.encodeToString(sign(payload));
    }

    /** The user the token names, or empty when it is malformed, forged or expired. */
    Optional<UserId> verify(String token) {
        if (token == null || token.length() > MAX_LENGTH) {
            return Optional.empty();
        }
        int dot = token.indexOf('.');
        if (dot < 0 || token.indexOf('.', dot + 1) >= 0) {
            return Optional.empty();
        }
        byte[] payload;
        byte[] signature;
        try {
            payload = DECODER.decode(token.substring(0, dot));
            signature = DECODER.decode(token.substring(dot + 1));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (payload.length != PAYLOAD_BYTES || !TokenHasher.constantTimeEquals(sign(payload), signature)) {
            return Optional.empty();
        }
        ByteBuffer fields = ByteBuffer.wrap(payload);
        UUID user = new UUID(fields.getLong(), fields.getLong());
        Instant expires = Instant.ofEpochSecond(fields.getLong());
        return expires.isAfter(clock.instant()) ? Optional.of(new UserId(user)) : Optional.empty();
    }

    private byte[] sign(byte[] payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(DOMAIN);
            mac.update((byte) 0);
            return mac.doFinal(payload);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }
}
