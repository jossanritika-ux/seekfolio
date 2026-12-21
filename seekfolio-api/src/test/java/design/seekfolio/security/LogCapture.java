package design.seekfolio.security;

import java.util.ArrayList;
import java.util.List;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

/**
 * Collects everything the named loggers write while open, at DEBUG: the formatted message and any
 * exception with its full stack trace and cause chain. A test asserts that none of its secret
 * strings occur in {@link #text()}.
 */
public final class LogCapture implements AutoCloseable {

    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final List<Logger> raised = new ArrayList<>();
    private final List<Level> before = new ArrayList<>();

    /** Captures the given logger name prefixes at DEBUG (their levels are restored on close). */
    public LogCapture(String... loggerNames) {
        appender.start();
        root.addAppender(appender);
        for (String name : loggerNames) {
            Logger logger = (Logger) LoggerFactory.getLogger(name);
            raised.add(logger);
            before.add(logger.getLevel());
            logger.setLevel(Level.DEBUG);
        }
    }

    /** Every captured event as one text: logger, level, message, and the whole exception if any. */
    public String text() {
        StringBuilder out = new StringBuilder();
        for (ILoggingEvent event : List.copyOf(appender.list)) {
            out.append(event.getLoggerName()).append(' ').append(event.getLevel()).append(' ')
                    .append(event.getFormattedMessage()).append('\n');
            if (event.getThrowableProxy() != null) {
                out.append(ThrowableProxyUtil.asString(event.getThrowableProxy())).append('\n');
            }
        }
        return out.toString();
    }

    public List<ILoggingEvent> events() {
        return List.copyOf(appender.list);
    }

    @Override
    public void close() {
        root.detachAppender(appender);
        for (int i = 0; i < raised.size(); i++) {
            raised.get(i).setLevel(before.get(i));
        }
    }
}
