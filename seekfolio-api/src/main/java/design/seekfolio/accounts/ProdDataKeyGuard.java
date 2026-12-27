package design.seekfolio.accounts;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * In the {@code prod} profile the data key must be a real one: {@code SEEKFOLIO_DATA_KEY} set, base64 of
 * exactly 32 bytes, and not the development key; a previous key, when set, must be 32 bytes too. Anything
 * else stops the start-up, naming the variable and never its value. Without it, resumes and profiles
 * would be stored under a key that is public in the source, or the first save would fail.
 */
@Component
@Profile("prod")
class ProdDataKeyGuard {

    ProdDataKeyGuard(DataKeyProperties properties) {
        if (properties.key().isEmpty()) {
            throw new IllegalStateException("SEEKFOLIO_DATA_KEY must be set when the prod profile is active "
                    + "(base64 of 32 random bytes: openssl rand -base64 32)");
        }
        if (properties.key().equals(DataKeyProperties.DEVELOPMENT_KEY)) {
            throw new IllegalStateException("SEEKFOLIO_DATA_KEY must not be the development key "
                    + "when the prod profile is active");
        }
        DataCipher.decodeKey(properties.key(), "SEEKFOLIO_DATA_KEY");
        if (!properties.previousKey().isEmpty()) {
            DataCipher.decodeKey(properties.previousKey(), "SEEKFOLIO_DATA_KEY_PREVIOUS");
        }
    }
}
