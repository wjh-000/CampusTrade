package cn.campustrade.common;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class TraceFilterTest {
    @ParameterizedTest
    @CsvSource({"499,INFO,request", "500,WARN,slow_request", "501,WARN,slow_request"})
    void logsExactlyOnceAtConfiguredBoundary(long elapsed, String level, String event) throws Exception {
        var clock = new AtomicLong();
        var filter = new TraceFilter(500, clock::get);
        var request = new MockHttpServletRequest("GET", "/api/items");
        request.setQueryString("q=private-query");
        request.addHeader("Authorization", "Bearer private-token");
        var response = new MockHttpServletResponse();
        var logger = (Logger) LoggerFactory.getLogger(TraceFilter.class);
        var oldLevel = logger.getLevel();
        var captured = new ListAppender<ILoggingEvent>() {
            @Override protected void append(ILoggingEvent entry) {
                // 在过滤器释放 MDC 前保留现场。
                entry.prepareForDeferredProcessing();
                super.append(entry);
            }
        };
        captured.start();
        logger.setLevel(Level.INFO);
        logger.addAppender(captured);
        try {
            filter.doFilter(request, response, (req, res) -> clock.set(TimeUnit.MILLISECONDS.toNanos(elapsed)));
            assertEquals(1, captured.list.size());
            var line = captured.list.get(0);
            assertEquals(level, line.getLevel().toString());
            assertEquals("event=" + event + " method=GET path=/api/items status=200 durationMs="
                    + elapsed + " thresholdMs=500", line.getFormattedMessage());
            assertNotNull(response.getHeader("X-Request-Id"));
            assertEquals(response.getHeader("X-Request-Id"), line.getMDCPropertyMap().get("requestId"));
            assertNull(MDC.get("requestId"));
        } finally {
            logger.detachAppender(captured);
            logger.setLevel(oldLevel);
            captured.stop();
        }
    }

    @Test void rejectsNonPositiveThreshold() {
        assertThrows(IllegalArgumentException.class, () -> new TraceFilter(0));
    }
}
