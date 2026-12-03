package in.codefarm.optic.autoconfigure.ui;

import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Matches {@code optic.ui.access} of {@code ROLE} or {@code LOCALHOST} (which means ROLE once Spring Security is present). */
public final class OnSecuredUiAccessCondition extends SpringBootCondition {

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String access = context.getEnvironment()
                .getProperty("optic.ui.access", "LOCALHOST")
                .trim();
        return "ROLE".equalsIgnoreCase(access) || "LOCALHOST".equalsIgnoreCase(access)
                ? ConditionOutcome.match("optic.ui.access is " + access)
                : ConditionOutcome.noMatch("optic.ui.access is " + access);
    }
}
