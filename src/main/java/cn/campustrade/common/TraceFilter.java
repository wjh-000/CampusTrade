package cn.campustrade.common;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.slf4j.*;
import org.slf4j.event.Level;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

@Component
@Order(-200)
class TraceFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(TraceFilter.class);
    private static final String INVALID_SELLING = TraceFilter.class.getName() + ".invalidSelling";
    private static final String INVALID_ORDER_ACTION = TraceFilter.class.getName() + ".invalidOrderAction";
    private static final PathPattern ORDER_ACTION = PathPatternParser.defaultInstance.parse("/api/orders/{id}/{action}");
    // 日志只需按斜杠识别路径结构，避免在 finally 中再次解码用户提交的路径。
    private static final PathContainer.Options RAW_PATH = PathContainer.Options.create('/', false);
    private final long slowRequestMs;
    private final LongSupplier nanoTime;

    @Autowired
    TraceFilter(@Value("${trade.slow-request-ms}") long slowRequestMs) {
        this(slowRequestMs, System::nanoTime);
    }

    // 测试传入可控时钟，精确覆盖临界值，避免依赖线程休眠。
    TraceFilter(long slowRequestMs, LongSupplier nanoTime) {
        if (slowRequestMs < 1) throw new IllegalArgumentException("trade.slow-request-ms 必须为正整数");
        this.slowRequestMs = slowRequestMs;
        this.nanoTime = nanoTime;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = nanoTime.getAsLong();
        String id = UUID.randomUUID().toString();
        try (var ignored = MDC.putCloseable("requestId", id)) {
            response.setHeader("X-Request-Id", id);
            try {
                chain.doFilter(request, response);
            } finally {
                // 不记录密码、令牌、请求体或查询参数。
                if (request.getRequestURI().startsWith("/api/")) {
                    long elapsedMs = TimeUnit.NANOSECONDS.toMillis(nanoTime.getAsLong() - start);
                    boolean slow = elapsedMs >= slowRequestMs;
                    int status = response.getStatus();
                    // 每次请求只写一条访问日志，方便按事件名称筛选且不重复计数。
                    log.atLevel(slow ? Level.WARN : Level.INFO)
                            .log("event={} method={} path={} status={} durationMs={} thresholdMs={}{}",
                                    slow ? "slow_request" : "request", request.getMethod(),
                                    logPath(request, status), status, elapsedMs, slowRequestMs,
                                    rejectionSuffix(request));
                }
            }
        }
    }

    static void markInvalidOrderAction(HttpServletRequest request) {
        // 只接受 Spring 已匹配的订单路由，其他接口的同名参数不应误标。
        if (ORDER_ACTION.getPatternString().equals(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE))) {
            request.setAttribute(INVALID_ORDER_ACTION, Boolean.TRUE);
        }
    }

    private static String logPath(HttpServletRequest request, int status) {
        String uri = request.getRequestURI();
        if (Boolean.TRUE.equals(request.getAttribute(INVALID_ORDER_ACTION))) return ORDER_ACTION.getPatternString();
        // 未登录或编号无效时，框架还没有检查操作名。只隐藏路径，不猜测出错字段。
        if ((status == 400 || status == 401) && "POST".equals(request.getMethod())
                && ORDER_ACTION.matches(PathContainer.parsePath(uri, RAW_PATH))) {
            return ORDER_ACTION.getPatternString();
        }
        return uri;
    }

    // 标志只存于当前请求，不传递用户填写的值，也不另写一条日志。
    static void markInvalidSelling(HttpServletRequest request) {
        request.setAttribute(INVALID_SELLING, Boolean.TRUE);
    }

    private static String rejectionSuffix(HttpServletRequest request) {
        // 只接收异常处理器写入的标志或枚举，不从查询字符串或错误文案中取值。
        if (Boolean.TRUE.equals(request.getAttribute(INVALID_ORDER_ACTION))) return " invalidField=action";
        if (Boolean.TRUE.equals(request.getAttribute(INVALID_SELLING))) return " invalidField=selling";
        Object page = request.getAttribute(PaginationProblem.Field.class.getName());
        if (page instanceof PaginationProblem.Field field) return " invalidField=" + field.parameter;
        Object price = request.getAttribute(SearchPriceProblem.Reason.class.getName());
        if (price instanceof SearchPriceProblem.Reason reason) return " priceError=" + reason.name();
        return "";
    }
}
