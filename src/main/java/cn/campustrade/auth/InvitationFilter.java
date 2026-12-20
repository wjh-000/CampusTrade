package cn.campustrade.auth;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.Arrays;
import java.util.regex.Pattern;

/** 临时体验专用。邀请仅用于进入站点，交易仍需注册并使用自己的 JWT。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
@ConditionalOnProperty(name="trade.invited", havingValue="true")
public class InvitationFilter extends OncePerRequestFilter {
    private static final Pattern HASHED = Pattern.compile("/assets/[A-Za-z0-9_.-]+-[A-Za-z0-9_-]{8}\\.(?:js|css|svg|webp)");
    private final String key;
    // 每次启动各不相同。公开探针只用于比对进程身份，不包含邀请密钥或用户信息。
    private final String instance = java.util.UUID.randomUUID().toString();

    public InvitationFilter(@Value("${trade.invite-key}") String key,
                            @Value("${spring.datasource.url}") String url,
                            @Value("${trade.seed}") boolean demo) {
        if (!key.matches("[a-f0-9]{48}") || !demo || !url.startsWith("jdbc:h2:mem:"))
            throw new IllegalArgumentException("分享仅允许独立的内存演示库和随机邀请密钥");
        this.key = key;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        res.setHeader("Cache-Control","no-store");
        res.setHeader("Referrer-Policy","no-referrer");
        res.setHeader("X-Robots-Tag","noindex, nofollow");
        res.setHeader("X-Frame-Options","DENY");
        String path = req.getRequestURI();
        if ("/invite/status".equals(path) && "GET".equals(req.getMethod())) {
            res.setContentType("text/plain;charset=UTF-8");
            res.getWriter().write(instance);
            return;
        }
        if ("/invite".equals(path) && "POST".equals(req.getMethod()) && key.equals(req.getHeader("X-Invite"))) {
            boolean secure = "https".equals(req.getHeader("X-Forwarded-Proto")) || req.isSecure();
            res.setHeader("Set-Cookie","ct_access="+key+"; Path=/; HttpOnly; SameSite=Lax"+(secure?"; Secure":""));
            res.setStatus(204);
            return;
        }
        var cookies = req.getCookies();
        if (cookies != null && Arrays.stream(cookies).anyMatch(c ->
                "ct_access".equals(c.getName()) && key.equals(c.getValue()))) {
            if (path.startsWith("/api/admin")) {
                res.setStatus(403);
                return;
            }
            // 仅缓存 Vite 带内容指纹的静态资源。认证、API 和用户照片都继续 no-store。
            if ("GET".equals(req.getMethod()) && HASHED.matcher(path).matches())
                res.setHeader("Cache-Control","private, max-age=31536000, immutable");
            chain.doFilter(req,res);
            return;
        }
        if (!"/".equals(path) || !"GET".equals(req.getMethod())) {
            res.setStatus(403);
            return;
        }
        // 片段不会随初次请求发送，也不进入服务器访问日志。
        res.setContentType("text/html;charset=UTF-8");
        res.getWriter().write("""
            <!doctype html><html lang="zh"><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>CampusTrade · 邀请体验</title>
            <body style="max-width:30rem;margin:14vh auto;padding:24px;font:16px/1.8 system-ui;color:#15463c">
            <h2>CampusTrade · 邀请体验</h2>
            <p id="tip">请使用完整邀请链接或重新扫码。</p>
            <p>仅供模拟交易。请使用临时密码，不填写真实个人信息。分享结束后数据清空。</p>
            <script>
            const key = location.hash.slice(1)
            history.replaceState(null, '', '/')
            if (/^[a-f0-9]{48}$/.test(key)) {
              document.querySelector('#tip').textContent = '正在验证邀请…'
              fetch('/invite', {method:'POST',headers:{'X-Invite':key}})
                .then(r => { if (r.ok) location.replace(location.protocol === 'https:' ? '/?cdn=1' : '/'); else throw Error() })
                .catch(() => document.querySelector('#tip').textContent = '邀请无效或连接中断，请重新扫码。')
            }
            </script></body></html>
            """);
    }
}
