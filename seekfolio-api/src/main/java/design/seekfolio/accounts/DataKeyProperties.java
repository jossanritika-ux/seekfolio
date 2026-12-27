package design.seekfolio.accounts;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code seekfolio.data.*}: the keys that encrypt the stored profile and resume ({@link DataCipher}).
 * Both are base64 of 32 random bytes ({@code openssl rand -base64 32}); the environment variables are
 * {@code SEEKFOLIO_DATA_KEY} and {@code SEEKFOLIO_DATA_KEY_PREVIOUS}. Never logged and left out of
 * {@link #toString()}.
 *
 * @param key         the active key: encrypts every write. Blank outside {@code prod} means the fixed
 *                    development key, which is public in this source and protects nothing;
 *                    {@link ProdDataKeyGuard} refuses a blank or development key in {@code prod}.
 * @param previousKey optional, decrypt-only: the key a rotation replaced, picked by the id in each document
 */
@ConfigurationProperties("seekfolio.data")
public record DataKeyProperties(String key, String previousKey) {

    /** Base64 of the ASCII text {@code development-only-seekfolio-key!!} (32 bytes). */
    static final String DEVELOPMENT_KEY = "ZGV2ZWxvcG1lbnQtb25seS1zZWVrZm9saW8ta2V5ISE=";

    public DataKeyProperties {
        key = key == null ? "" : key.strip();
        previousKey = previousKey == null ? "" : previousKey.strip();
    }

    /** The key to encrypt with: the configured one, or the development key when none is configured. */
    String activeKey() {
        return key.isEmpty() ? DEVELOPMENT_KEY : key;
    }

    @Override
    public String toString() {
        return "DataKeyProperties[]";
    }
}
