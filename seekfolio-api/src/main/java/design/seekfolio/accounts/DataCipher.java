package design.seekfolio.accounts;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import design.seekfolio.shared.JacksonConfig;
import org.springframework.stereotype.Component;

/**
 * Application-level encryption of the stored profile and resume: AES-256-GCM, a fresh random 96-bit IV
 * for every write, and associated data naming the user and the kind of document, so a row copied to
 * another user or table does not decrypt. The stored value is the envelope
 * {@code {"enc":1,"kid":"<key id>","iv":"<base64>","ct":"<base64>"}}; the key id is the first 8 hex
 * characters of the SHA-256 of the key, and picks the active or the previous key on read.
 *
 * <p>A document with no {@code enc} field is an old plaintext one and is returned as it is; the next
 * write encrypts it. A failure to decrypt says only that the document is unreadable: no key, plaintext
 * or ciphertext is ever in a message or a log line.
 */
@Component
class DataCipher {

    static final String PROFILE = "profile";
    static final String RESUME = "resume";

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;

    private final SecureRandom random = new SecureRandom();
    private final ObjectMapper mapper = JacksonConfig.hardenedMapper();
    private final SecretKeySpec active;
    private final String activeId;
    private final SecretKeySpec previous;
    private final String previousId;

    DataCipher(DataKeyProperties properties) {
        byte[] key = decodeKey(properties.activeKey(), "SEEKFOLIO_DATA_KEY");
        this.active = new SecretKeySpec(key, "AES");
        this.activeId = keyId(key);
        if (properties.previousKey().isEmpty()) {
            this.previous = null;
            this.previousId = null;
        } else {
            byte[] old = decodeKey(properties.previousKey(), "SEEKFOLIO_DATA_KEY_PREVIOUS");
            this.previous = new SecretKeySpec(old, "AES");
            this.previousId = keyId(old);
        }
    }

    /** The key's bytes; anything but base64 of exactly 32 bytes is refused, naming the variable only. */
    static byte[] decodeKey(String base64, String variable) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(variable + " must be base64 of 32 bytes");
        }
        if (key.length != KEY_BYTES) {
            throw new IllegalStateException(variable + " must be base64 of 32 bytes");
        }
        return key;
    }

    private static String keyId(byte[] key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key)).substring(0, 8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is not available");
        }
    }

    /** @param kind {@link #PROFILE} or {@link #RESUME} @return the envelope, as JSON text */
    String seal(UserId user, String kind, String json) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, active, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad(user, kind));
            byte[] ciphertext = cipher.doFinal(json.getBytes(StandardCharsets.UTF_8));
            ObjectNode envelope = mapper.createObjectNode();
            envelope.put("enc", 1);
            envelope.put("kid", activeId);
            envelope.put("iv", Base64.getEncoder().encodeToString(iv));
            envelope.put("ct", Base64.getEncoder().encodeToString(ciphertext));
            return envelope.toString();
        } catch (GeneralSecurityException e) {
            throw unreadable();
        }
    }

    /** The document's JSON text: decrypted, or as stored when it is an old plaintext document. */
    String open(UserId user, String kind, String stored) {
        JsonNode node;
        try {
            node = mapper.readTree(stored);
        } catch (JsonProcessingException e) {
            throw unreadable();
        }
        if (node == null || !node.isObject() || !node.has("enc")) {
            return stored;
        }
        try {
            SecretKeySpec key = keyFor(node.path("kid").asText(""));
            if (node.path("enc").asInt() != 1 || key == null) {
                throw unreadable();
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS,
                    Base64.getDecoder().decode(node.path("iv").asText(""))));
            cipher.updateAAD(aad(user, kind));
            return new String(cipher.doFinal(Base64.getDecoder().decode(node.path("ct").asText(""))), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // Not chained: nothing of the failed document or the key goes into a message.
            throw unreadable();
        }
    }

    private SecretKeySpec keyFor(String id) {
        if (id.equals(activeId)) {
            return active;
        }
        return previous != null && id.equals(previousId) ? previous : null;
    }

    private static byte[] aad(UserId user, String kind) {
        return ("seekfolio:" + kind + ":" + user.value()).getBytes(StandardCharsets.UTF_8);
    }

    private static AccountException unreadable() {
        return new AccountException("stored document is not readable");
    }
}
