package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;

/**
 * Captures every WARN, ERROR, and FATAL log emitted while a scenario is running
 * and writes it directly into the scenario trace on the thread's channel.
 */
public final class TraceLogAppender extends AbstractAppender {
    @FunctionalInterface
    public interface LogTraceSink {
        void recordLog(String levelName, JsonObject data);
    }

    private static volatile TraceLogAppender instance;
    private static volatile LogTraceSink activeContext;
    private static final ThreadLocal<Boolean> REENTRANT = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private TraceLogAppender() {
        super("RotcennocVerifierLogAppender", null, null, false, Property.EMPTY_ARRAY);
    }

    public static synchronized void install() {
        if (instance != null) {
            return;
        }
        LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
        Configuration config = ctx.getConfiguration();
        TraceLogAppender appender = new TraceLogAppender();
        appender.start();
        config.addAppender(appender);
        LoggerConfig root = config.getRootLogger();
        root.addAppender(appender, Level.WARN, null);
        ctx.updateLoggers();
        instance = appender;
    }

    public static void bind(LogTraceSink context) {
        activeContext = context;
    }

    public static void unbind() {
        activeContext = null;
    }

    @Override
    public void append(LogEvent event) {
        if (REENTRANT.get()) {
            return;
        }
        if (!event.getLevel().isMoreSpecificThan(Level.WARN)) {
            return;
        }
        LogTraceSink ctx = activeContext;
        if (ctx == null) {
            return;
        }
        REENTRANT.set(Boolean.TRUE);
        try {
            JsonObject data = new JsonObject();
            data.addProperty("logger", event.getLoggerName() == null ? "" : event.getLoggerName());
            data.addProperty("level", event.getLevel().name());
            data.addProperty("message", event.getMessage() == null ? "" : event.getMessage().getFormattedMessage());
            Throwable thrown = event.getThrown();
            if (thrown != null) {
                data.addProperty("thrown", thrown.getClass().getName());
            } else {
                data.add("thrown", JsonNull.INSTANCE);
            }
            ctx.recordLog(event.getLevel().name(), data);
        } finally {
            REENTRANT.set(Boolean.FALSE);
        }
    }
}
