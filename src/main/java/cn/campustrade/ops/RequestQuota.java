package cn.campustrade.ops;

import cn.campustrade.common.Api;
import cn.campustrade.model.Account;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.*;
import jakarta.servlet.http.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class RequestQuota implements WebMvcConfigurer, HandlerInterceptor {
    private final Cache<String,AtomicInteger> windows = Caffeine.newBuilder().maximumSize(30000)
            .expireAfterWrite(Duration.ofSeconds(60)).build();
    private final ObjectMapper json;

    public RequestQuota(ObjectMapper json) { this.json = json; }

    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/auth/login","/api/auth/register","/api/orders",
                "/api/promotions/*/claim","/api/bids","/api/assistant/vision");
    }

    public boolean preHandle(HttpServletRequest req,HttpServletResponse res,Object handler) throws java.io.IOException {
        if (!"POST".equals(req.getMethod()) && !"PUT".equals(req.getMethod())) return true;
        String path = req.getRequestURI();
        var auth = SecurityContextHolder.getContext().getAuthentication();
        String actor = auth!=null && auth.getPrincipal() instanceof Account a ? "u"+a.id : req.getRemoteAddr();
        int max = path.endsWith("/vision") ? 12 : path.contains("/auth/") ? 60 : 40;
        if (windows.get(actor+":"+path,k -> new AtomicInteger()).incrementAndGet()<=max) return true;
        res.setStatus(429);
        res.setHeader("Retry-After","60");
        res.setContentType("application/json;charset=UTF-8");
        json.writeValue(res.getOutputStream(),Api.error("RATE_LIMIT","请求过于频繁，请稍后重试"));
        return false;
    }
}
