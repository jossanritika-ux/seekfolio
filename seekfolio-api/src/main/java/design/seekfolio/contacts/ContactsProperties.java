package design.seekfolio.contacts;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code seekfolio.contacts.*} in application.yml. {@code enabled} defaults to false; the key
 * comes from {@code HUNTER_API_KEY} and is never logged or returned, so {@code toString} omits it.
 */
@ConfigurationProperties("seekfolio.contacts")
public record ContactsProperties(boolean enabled, String hunterApiKey) {

    public ContactsProperties {
        hunterApiKey = hunterApiKey == null ? "" : hunterApiKey.strip();
    }

    @Override
    public String toString() {
        return "ContactsProperties[enabled=" + enabled + ", hunterApiKey=" + (hunterApiKey.isEmpty() ? "unset" : "set") + "]";
    }
}
