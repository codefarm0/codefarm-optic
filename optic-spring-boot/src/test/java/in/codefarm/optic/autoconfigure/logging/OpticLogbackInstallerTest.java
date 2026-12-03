package in.codefarm.optic.autoconfigure.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.buffer.SignalType;
import in.codefarm.optic.collect.log.LogEventMapper;
import in.codefarm.optic.collect.log.OpticLogbackAppender;
import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.LogLevel;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class OpticLogbackInstallerTest {

    private final SignalBuffer buffer = new SignalBuffer(1, 1, 100);
    private final OpticLogbackInstaller installer = new OpticLogbackInstaller(new OpticLogbackAppender(
            buffer,
            new LogEventMapper(new InstanceIdentity("shop", "host", null, Instant.EPOCH), "traceId", "spanId"),
            LogLevel.INFO));

    @AfterEach
    void detach() {
        installer.destroy();
    }

    @Test
    void attachesToRootLoggerAndCapturesEvents() {
        installer.afterSingletonsInstantiated();

        LoggerFactory.getLogger("com.shop.Test").info("hello");

        assertThat(installer.isAttached()).isTrue();
        assertThat(buffer.size(SignalType.LOG)).isEqualTo(1);
    }

    @Test
    void reattachesAfterLogbackReset() {
        installer.afterSingletonsInstantiated();
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();

        context.reset();

        assertThat(installer.isAttached()).isTrue();
    }

    @Test
    void detachesOnDestroy() {
        installer.afterSingletonsInstantiated();

        installer.destroy();

        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        assertThat(context.getLogger(Logger.ROOT_LOGGER_NAME).getAppender(OpticLogbackAppender.NAME))
                .isNull();
        assertThat(installer.isAttached()).isFalse();
    }
}
