package design.seekfolio.accounts;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Login tokens and session ids: 256 random bits handed to the person, only their SHA-256 kept by us.
 * The values are random, not chosen, so an unsalted fast hash is enough: there is nothing to guess.
 */
final class TokenHasher {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int BYTES = 32;

    private TokenHasher() {
    }

    /** 32 random bytes from {@link SecureRandom}, URL-safe base64 without padding (43 characters). */
    static String newToken() {
        byte[] bytes = new byte[BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** SHA-256 of the token's UTF-8 bytes: what the database stores. */
    static byte[] hash(String token) {
        return sha256(token);
    }

    /** SHA-256 of a label and the token: a value derived from a secret that is not the stored hash. */
    static byte[] derive(String label, String token) {
        return sha256(label + ':' + token);
    }

    /** Compares two byte arrays in time that does not depend on where they first differ. */
    static boolean constantTimeEquals(byte[] a, byte[] b) {
        return MessageDigest.isEqual(a, b);
    }

    /** True when {@code value} has the shape {@link #newToken()} makes: a cheap check before any hashing or SQL. */
    static boolean looksLikeToken(String value) {
        if (value == null || value.length() != 43) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean ok = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-' || c == '_';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
    }
}
