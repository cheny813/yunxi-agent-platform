package io.yunxi.app;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 坏包观测解析器契约：对请求体反序列化失败补记「方法/路径/来源/Content-Type/原因」诊断日志，
 * 且永远不消费异常（返回 null 交回默认解析链），保证 400 响应语义不变。
 */
class WebObservationConfigurationTest {

    private ListAppender<ILoggingEvent> appender;
    private Logger logger;
    private WebObservationConfiguration.MalformedBodyObservationResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new WebObservationConfiguration.MalformedBodyObservationResolver();
        logger = (Logger) LoggerFactory.getLogger(WebObservationConfiguration.MalformedBodyObservationResolver.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void malformedBodyLogsRequestContextAndReturnsNull() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/chat/completions");
        request.setRemoteAddr("127.0.0.1");
        request.setContentType("application/json");
        HttpMessageNotReadableException ex = new HttpMessageNotReadableException(
                "JSON parse error: Invalid UTF-8 start byte 0xb2",
                new java.io.CharConversionException("Invalid UTF-8 start byte 0xb2"),
                new org.springframework.mock.http.MockHttpInputMessage(new byte[0]));

        assertNull(resolver.resolveException(request, new MockHttpServletResponse(), null, ex));

        assertEquals(1, appender.list.size());
        ILoggingEvent event = appender.list.get(0);
        assertEquals(Level.WARN, event.getLevel());
        String formatted = event.getFormattedMessage();
        assertTrue(formatted.contains("/v1/chat/completions"), "日志应包含请求路径");
        assertTrue(formatted.contains("POST"), "日志应包含请求方法");
        assertTrue(formatted.contains("127.0.0.1"), "日志应包含来源地址");
        assertTrue(formatted.contains("Invalid UTF-8"), "日志应包含失败原因");
    }

    @Test
    void otherExceptionsAreNotConsumedAndNotLogged() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/conversations");
        IllegalStateException ex = new IllegalStateException("unrelated");

        assertNull(resolver.resolveException(request, new MockHttpServletResponse(), null, ex));
        assertEquals(0, appender.list.size());
    }
}
