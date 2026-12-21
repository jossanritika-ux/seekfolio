package design.seekfolio.accounts;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code seekfolio.accounts.google.*} in application.yml.
 *
 * <p>Google sign-in is on only when both the client id and the secret are set; otherwise its endpoints
 * answer 404 and nothing of it starts ({@link GoogleSignInEnabled}). The secret is never printed:
 * {@link #toString()} leaves it out.
 *
 * @param clientId     the OAuth client id from the Google Cloud Console ({@code SEEKFOLIO_GOOGLE_CLIENT_ID})
 * @param clientSecret the OAuth client secret ({@code SEEKFOLIO_GOOGLE_CLIENT_SECRET})
 * @param issuer       where Google's discovery document, token endpoint and signing keys are found; only
 *                     a test points it elsewhere
 */
@ConfigurationProperties("seekfolio.accounts.google")
public record GoogleSignInProperties(String clientId, String clientSecret, String issuer) {

    public GoogleSignInProperties {
        clientId = clientId == null ? "" : clientId.strip();
        clientSecret = clientSecret == null ? "" : clientSecret.strip();
        issuer = issuer == null || issuer.isBlank() ? "https://accounts.google.com" : issuer.strip();
    }

    boolean enabled() {
        return !clientId.isEmpty() && !clientSecret.isEmpty();
    }

    @Override
    public String toString() {
        return "GoogleSignInProperties[enabled=" + enabled() + ", issuer=" + issuer + "]";
    }
}
