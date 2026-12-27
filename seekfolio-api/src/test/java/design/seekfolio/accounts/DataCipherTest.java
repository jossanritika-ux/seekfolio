package design.seekfolio.accounts;

import java.util.Base64;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The stored-document cipher: AES-256-GCM with the user and the kind of document bound in as associated data. */
class DataCipherTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DOCUMENT = "{\"lines\":[\"Zebediah Quux\"],\"fileName\":\"zq.pdf\"}";
    private static final UserId ANN = new UserId(UUID.randomUUID());
    private static final UserId BOB = new UserId(UUID.randomUUID());

    private static String key(int seed) {
        byte[] bytes = new byte[32];
        java.util.Arrays.fill(bytes, (byte) seed);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static DataCipher cipher(String key, String previous) {
        return new DataCipher(new DataKeyProperties(key, previous));
    }

    @Test
    void aDocumentRoundTripsAndTheEnvelopeHoldsNoPlaintext() throws Exception {
        DataCipher cipher = cipher(key(1), "");

        String sealed = cipher.seal(ANN, DataCipher.RESUME, DOCUMENT);

        ObjectNode envelope = (ObjectNode) JSON.readTree(sealed);
        assertThat(envelope.fieldNames()).toIterable().containsExactlyInAnyOrder("enc", "kid", "iv", "ct");
        assertThat(envelope.get("enc").intValue()).isEqualTo(1);
        assertThat(envelope.get("kid").textValue()).matches("[0-9a-f]{8}");
        assertThat(Base64.getDecoder().decode(envelope.get("iv").textValue())).hasSize(12);
        assertThat(sealed).doesNotContain("Zebediah", "zq.pdf");
        assertThat(cipher.open(ANN, DataCipher.RESUME, sealed)).isEqualTo(DOCUMENT);
    }

    @Test
    void everyWriteUsesAFreshIv() throws Exception {
        DataCipher cipher = cipher(key(1), "");

        String first = cipher.seal(ANN, DataCipher.RESUME, DOCUMENT);
        String second = cipher.seal(ANN, DataCipher.RESUME, DOCUMENT);

        assertThat(JSON.readTree(first).get("iv")).isNotEqualTo(JSON.readTree(second).get("iv"));
        assertThat(JSON.readTree(first).get("ct")).isNotEqualTo(JSON.readTree(second).get("ct"));
    }

    @Test
    void aWrongKeyDoesNotOpenAndTheMessageCarriesNothing() {
        String sealed = cipher(key(1), "").seal(ANN, DataCipher.RESUME, DOCUMENT);

        assertThatThrownBy(() -> cipher(key(2), "").open(ANN, DataCipher.RESUME, sealed))
                .isInstanceOf(AccountException.class).hasMessage("stored document is not readable");
    }

    @Test
    void aRowCopiedToAnotherUserOrAnotherKindOfDocumentDoesNotOpen() {
        DataCipher cipher = cipher(key(1), "");
        String sealed = cipher.seal(ANN, DataCipher.RESUME, DOCUMENT);

        assertThatThrownBy(() -> cipher.open(BOB, DataCipher.RESUME, sealed)).isInstanceOf(AccountException.class);
        assertThatThrownBy(() -> cipher.open(ANN, DataCipher.PROFILE, sealed)).isInstanceOf(AccountException.class);
    }

    @Test
    void aChangedCiphertextIvOrKeyIdDoesNotOpen() throws Exception {
        DataCipher cipher = cipher(key(1), "");
        ObjectNode envelope = (ObjectNode) JSON.readTree(cipher.seal(ANN, DataCipher.RESUME, DOCUMENT));

        for (String field : new String[] {"ct", "iv", "kid"}) {
            ObjectNode changed = envelope.deepCopy();
            byte[] raw = field.equals("kid") ? new byte[0] : Base64.getDecoder().decode(envelope.get(field).textValue());
            if (raw.length > 0) {
                raw[0] ^= 1;
                changed.put(field, Base64.getEncoder().encodeToString(raw));
            } else {
                changed.put(field, "00000000");
            }
            assertThatThrownBy(() -> cipher.open(ANN, DataCipher.RESUME, changed.toString())).as(field)
                    .isInstanceOf(AccountException.class).hasMessage("stored document is not readable");
        }
        ObjectNode notBase64 = envelope.deepCopy();
        notBase64.put("ct", "***");
        assertThatThrownBy(() -> cipher.open(ANN, DataCipher.RESUME, notBase64.toString())).isInstanceOf(AccountException.class);
        ObjectNode otherVersion = envelope.deepCopy();
        otherVersion.put("enc", 2);
        assertThatThrownBy(() -> cipher.open(ANN, DataCipher.RESUME, otherVersion.toString())).isInstanceOf(AccountException.class);
    }

    @Test
    void aDocumentSealedWithThePreviousKeyOpensAfterARotationAndNewWritesUseTheActiveKey() throws Exception {
        String sealedBefore = cipher(key(1), "").seal(ANN, DataCipher.RESUME, DOCUMENT);

        DataCipher rotated = cipher(key(2), key(1));

        assertThat(rotated.open(ANN, DataCipher.RESUME, sealedBefore)).isEqualTo(DOCUMENT);
        String sealedAfter = rotated.seal(ANN, DataCipher.RESUME, DOCUMENT);
        assertThat(JSON.readTree(sealedAfter).get("kid")).isNotEqualTo(JSON.readTree(sealedBefore).get("kid"));
        assertThat(cipher(key(2), "").open(ANN, DataCipher.RESUME, sealedAfter)).isEqualTo(DOCUMENT);
        // Without the previous key the old document is gone for good.
        assertThatThrownBy(() -> cipher(key(2), "").open(ANN, DataCipher.RESUME, sealedBefore)).isInstanceOf(AccountException.class);
    }

    @Test
    void anOldPlaintextDocumentPassesThroughUnchanged() {
        DataCipher cipher = cipher(key(1), "");

        assertThat(cipher.open(ANN, DataCipher.RESUME, DOCUMENT)).isEqualTo(DOCUMENT);
        assertThat(cipher.open(ANN, DataCipher.PROFILE, "{\"name\":\"Ann\"}")).isEqualTo("{\"name\":\"Ann\"}");
    }

    @Test
    void aBlankKeyMeansTheDevelopmentKeyAndABadOneIsRefusedNamingTheVariable() {
        DataCipher dev = cipher("", "");
        assertThat(dev.open(ANN, DataCipher.RESUME, dev.seal(ANN, DataCipher.RESUME, DOCUMENT))).isEqualTo(DOCUMENT);

        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> cipher(shortKey, "")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SEEKFOLIO_DATA_KEY").hasMessageNotContaining(shortKey);
        assertThatThrownBy(() -> cipher(key(1), "not base64 !")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SEEKFOLIO_DATA_KEY_PREVIOUS");
    }

    @Test
    void theKeysNeverShowInToString() {
        assertThat(new DataKeyProperties(key(1), key(2)).toString()).doesNotContain(key(1)).doesNotContain(key(2));
    }
}
