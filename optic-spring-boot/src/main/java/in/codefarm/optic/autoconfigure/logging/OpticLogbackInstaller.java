package in.codefarm.optic.autoconfigure.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggerContextListener;
import ch.qos.logback.core.Appender;
import in.codefarm.optic.collect.log.OpticLogbackAppender;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * Attaches {@link OpticLogbackAppender} to the root logger once the context is ready, re-attaches it when Logback is
 * reset (e.g. a configuration reload), and detaches it on shutdown (LLD §8.4). Idempotent by appender name.
 */
public final class OpticLogbackInstaller implements SmartInitializingSingleton, DisposableBean {

    private static final org.slf4j.Logger log = LoggerFactory.getLogger(OpticLogbackInstaller.class);

    private final OpticLogbackAppender appender;
    private final ResetListener resetListener = new ResetListener();
    private @Nullable LoggerContext context;

    public OpticLogbackInstaller(OpticLogbackAppender appender) {
        this.appender = appender;
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext loggerContext)) {
            log.info("Optic log capture disabled: Logback is not the active logging system");
            return;
        }
        context = loggerContext;
        attach(loggerContext);
        loggerContext.addListener(resetListener);
    }

    @Override
    public void destroy() {
        LoggerContext current = context;
        if (current == null) {
            return;
        }
        current.removeListener(resetListener);
        Logger root = current.getLogger(Logger.ROOT_LOGGER_NAME);
        if (root.getAppender(OpticLogbackAppender.NAME) == appender) {
            root.detachAppender(appender);
        }
        appender.stop();
        context = null;
    }

    public boolean isAttached() {
        LoggerContext current = context;
        return current != null
                && current.getLogger(Logger.ROOT_LOGGER_NAME).getAppender(OpticLogbackAppender.NAME) == appender;
    }

    private void attach(LoggerContext loggerContext) {
        Logger root = loggerContext.getLogger(Logger.ROOT_LOGGER_NAME);
        Appender<ILoggingEvent> existing = root.getAppender(OpticLogbackAppender.NAME);
        if (existing == appender && appender.isStarted()) {
            return;
        }
        if (existing != null) {
            // Another (older) application context in this JVM registered Optic; the newest context wins.
            root.detachAppender(existing);
        }
        appender.setContext(loggerContext);
        appender.start();
        root.addAppender(appender);
    }

    private final class ResetListener implements LoggerContextListener {

        @Override
        public boolean isResetResistant() {
            return true;
        }

        @Override
        public void onStart(LoggerContext loggerContext) {}

        @Override
        public void onReset(LoggerContext loggerContext) {
            attach(loggerContext);
        }

        @Override
        public void onStop(LoggerContext loggerContext) {}

        @Override
        public void onLevelChange(Logger logger, Level level) {}
    }
}
