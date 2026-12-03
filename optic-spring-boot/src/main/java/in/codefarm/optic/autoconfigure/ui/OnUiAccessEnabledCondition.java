package in.codefarm.optic.autoconfigure.ui;

import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Matches unless {@code optic.ui.access=DISABLED}. */
public final class OnUiAccessEnabledCondition extends SpringBootCondition {

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String access = context.getEnvironment().getProperty("optic.ui.access", "LOCALHOST");
        return "DISABLED".equalsIgnoreCase(access.trim())
                ? ConditionOutcome.noMatch("optic.ui.access is DISABLED")
                : ConditionOutcome.match("optic.ui.access is " + access);
    }
}
