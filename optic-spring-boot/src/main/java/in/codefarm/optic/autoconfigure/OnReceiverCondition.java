package in.codefarm.optic.autoconfigure;

import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Matches unless {@code optic.url} is set: this Optic then keeps its own data and may take data from others. */
class OnReceiverCondition extends SpringBootCondition {

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return isSender(context.getEnvironment())
                ? ConditionOutcome.noMatch("optic.url is set")
                : ConditionOutcome.match("optic.url is not set");
    }

    /** An empty value, e.g. from an unset environment variable, counts as not set. */
    static boolean isSender(Environment environment) {
        return !environment.getProperty("optic.url", "").isBlank();
    }
}
