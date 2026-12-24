package in.codefarm.optic.autoconfigure;

import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Matches when {@code optic.url} is set: this Optic then sends its data there. */
final class OnSenderCondition extends OnReceiverCondition {

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        ConditionOutcome receiver = super.getMatchOutcome(context, metadata);
        return new ConditionOutcome(!receiver.isMatch(), receiver.getMessage());
    }
}
