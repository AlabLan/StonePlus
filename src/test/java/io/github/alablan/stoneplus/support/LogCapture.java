package io.github.alablan.stoneplus.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 反压测试日志捕获工具 - 用于断言 CallerRunsPolicy 未触发等场景.
 * <p>
 * 用法:
 * <pre>{@code
 *   try (LogCapture capture = LogCapture.attachTo("io.github.alablan.stoneplus")) {
 *       // 触发一些日志
 *       doSomething();
 *       // 断言: 没有任何 task-worker-* 线程跑的 SSH 日志
 *       List<String> threadNames = capture.eventsOnThreadStartingWith("task-worker-");
 *       assertThat(threadNames).isEmpty();
 *   }
 * }</pre>
 *
 * @author Yanglf
 */
public final class LogCapture implements AutoCloseable {

    private final Logger logger;
    private final ListAppender<ILoggingEvent> appender;
    private final Level originalLevel;

    private LogCapture(Logger logger, ListAppender<ILoggingEvent> appender, Level originalLevel) {
        this.logger = logger;
        this.appender = appender;
        this.originalLevel = originalLevel;
    }

    /**
     * 给指定 logger 名挂载 ListAppender (默认 DEBUG 级, 捕获所有级别).
     */
    public static LogCapture attachTo(String loggerName) {
        Logger logger = (Logger) LoggerFactory.getLogger(loggerName);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Level original = logger.getLevel();
        // 临时降级到 DEBUG, 确保不漏关键事件
        logger.setLevel(Level.DEBUG);
        return new LogCapture(logger, appender, original);
    }

    /** 给 root logger 挂载 (覆盖所有 logger). */
    public static LogCapture attachToRoot() {
        return attachTo(Logger.ROOT_LOGGER_NAME);
    }

    /** 拿到全部捕获的事件. */
    public List<ILoggingEvent> events() {
        return List.copyOf(appender.list);
    }

    /** 拿到在指定线程名前缀下产生的所有日志消息. */
    public List<String> messagesOnThreadStartingWith(String threadNamePrefix) {
        return appender.list.stream()
                .filter(e -> e.getThreadName().startsWith(threadNamePrefix))
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.toList());
    }

    /** 拿到在指定线程名前缀下产生的所有事件 (含级别/logger). */
    public List<ILoggingEvent> eventsOnThreadStartingWith(String threadNamePrefix) {
        return appender.list.stream()
                .filter(e -> e.getThreadName().startsWith(threadNamePrefix))
                .collect(Collectors.toList());
    }

    /** 消息含指定子串的所有事件 (任意线程). */
    public List<ILoggingEvent> eventsWithMessageContaining(String substring) {
        return appender.list.stream()
                .filter(e -> e.getFormattedMessage().contains(substring))
                .collect(Collectors.toList());
    }

    @Override
    public void close() {
        logger.detachAppender(appender);
        appender.stop();
        logger.setLevel(originalLevel);
    }
}