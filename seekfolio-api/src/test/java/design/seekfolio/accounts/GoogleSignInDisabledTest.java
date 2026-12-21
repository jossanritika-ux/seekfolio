package design.seekfolio.accounts;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Google sign-in is off unless BOTH the client id and the secret are set: its two endpoints answer 404
 * like any path that does not exist, and no OAuth client, handler or registration is started (so there is
 * no discovery call to Google either). No database is needed.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestSessions.InMemoryAccounts.class)
class GoogleSignInDisabledTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ApplicationContext context;

    @Test
    void bothEndpointsAreNotFoundAndNothingStarts() throws Exception {
        for (String path : new String[] {"/api/auth/google", "/api/auth/google/callback"}) {
            mvc.perform(get(path).param("code", "x").param("state", "y"))
                    .andExpect(status().isNotFound())
                    .andExpect(content().json("{\"error\":\"not_found\"}", true))
                    .andExpect(header().doesNotExist("Set-Cookie"));
        }
        assertThat(context.getBeanNamesForType(GoogleSignInHandler.class)).isEmpty();
        assertThat(context.getBeanNamesForType(ClientRegistrationRepository.class)).isEmpty();
    }

    @Test
    void theSwitchNeedsBothTheIdAndTheSecret() {
        assertThat(enabled(null, null)).isFalse();
        assertThat(enabled("an-id", null)).isFalse();
        assertThat(enabled(null, "a-secret")).isFalse();
        assertThat(enabled("an-id", "")).isFalse();
        assertThat(enabled("an-id", "  ")).isFalse();
        assertThat(enabled("", "a-secret")).isFalse();
        assertThat(enabled("an-id", "a-secret")).isTrue();
    }

    @Test
    void thePropertiesNeverPrintTheSecret() {
        GoogleSignInProperties properties = new GoogleSignInProperties("an-id", "a-secret", null);

        assertThat(properties.enabled()).isTrue();
        assertThat(properties.issuer()).isEqualTo("https://accounts.google.com");
        assertThat(properties.toString()).doesNotContain("a-secret");
        assertThat(new GoogleSignInProperties("", "a-secret", "").enabled()).isFalse();
    }

    private static boolean enabled(String id, String secret) {
        MockEnvironment environment = new MockEnvironment();
        if (id != null) {
            environment.setProperty("seekfolio.accounts.google.client-id", id);
        }
        if (secret != null) {
            environment.setProperty("seekfolio.accounts.google.client-secret", secret);
        }
        ConditionContext context = mock(ConditionContext.class);
        when(context.getEnvironment()).thenReturn(environment);
        return new GoogleSignInEnabled().matches(context, mock(AnnotatedTypeMetadata.class));
    }
}
