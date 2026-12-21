package design.seekfolio.accounts;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** True when both {@code seekfolio.accounts.google.client-id} and {@code client-secret} are set and not blank. */
final class GoogleSignInEnabled implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return isSet(context, "seekfolio.accounts.google.client-id") && isSet(context, "seekfolio.accounts.google.client-secret");
    }

    private static boolean isSet(ConditionContext context, String property) {
        String value = context.getEnvironment().getProperty(property);
        return value != null && !value.isBlank();
    }
}
