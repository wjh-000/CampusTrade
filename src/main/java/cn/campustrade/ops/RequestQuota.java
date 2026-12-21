package cn.campustrade.ops;

import cn.campustrade.common.Api;
import cn.campustrade.model.Account;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.*;
import jakarta.servlet.http.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class RequestQuota implements WebMvcConfigurer, HandlerInterceptor {
    private final Cache<String,AtomicInteger> windows = Caffeine.newBuilder().maximumSize(30000)
            .expireAfterWrite(Duration.ofSeconds(60)).build();
    private final ObjectMapper json;

    private final boolean pilot;

    public RequestQuota(ObjectMapper json, Environment env) {
        this.json = json;
        this.pilot = env.matchesProfiles("prod", "preview", "railway");
    }

    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/auth/login","/api/auth/register","/api/orders",
                "/api/promotions/*/claim","/api/bids","/api/assistant/vision");
    }

    public boolean preHandle(HttpServletRequest req,HttpServletResponse res,Object handler) throws java.io.IOException {
        if (!"POST".equals(req.getMethod()) && !"PUT".equals(req.getMethod())) return true;
        // 根据匹配到的路由限流，登录和注册不能通过切换账号重置 IP 配额。
        String path = String.valueOf(req.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        var auth = SecurityContextHolder.getContext().getAuthentication();
        boolean credentials = path.startsWith("/api/auth/");
        String actor = !credentials && auth!=null && auth.getPrincipal() instanceof Account a ? "u"+a.id : req.getRemoteAddr();
        int max = path.endsWith("/vision") ? 12 : credentials ? 60 : 40;
        if (pilot && credentials) max = path.endsWith("/register") ? 5 : 15;
        if (windows.get(actor+":"+path,k -> new AtomicInteger()).incrementAndGet()<=max) return true;
        res.setStatus(429);
        res.setHeader("Retry-After","60");
        res.setContentType("application/json;charset=UTF-8");
        json.writeValue(res.getOutputStream(),Api.error("RATE_LIMIT","请求过于频繁，请稍后重试"));
        return false;
    }
}
