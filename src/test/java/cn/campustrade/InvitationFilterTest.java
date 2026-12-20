package cn.campustrade;

import cn.campustrade.auth.InvitationFilter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;

class InvitationFilterTest {
    private final String key = "a".repeat(48);
    private final InvitationFilter filter = new InvitationFilter(key, "jdbc:h2:mem:invite", true);

    @Test void rejectExistingDatabase() {
        assertThrows(IllegalArgumentException.class, () -> new InvitationFilter(key,"jdbc:h2:file:demo",true));
    }

    @Test void inviteOnly() throws Exception {
        for (String path : new String[]{"/api/config","/api/auth/login","/ws/chat","/invite"}) {
            var res = new MockHttpServletResponse();
            filter.doFilter(new MockHttpServletRequest("POST",path),res,new MockFilterChain());
            assertEquals(403,res.getStatus());
        }
        var req = new MockHttpServletRequest("POST","/invite");
        req.addHeader("X-Invite",key);
        req.addHeader("X-Forwarded-Proto","https");
        var res = new MockHttpServletResponse();
        filter.doFilter(req,res,new MockFilterChain());
        assertEquals(204,res.getStatus());
        assertTrue(res.getHeader("Set-Cookie").contains("Secure"));
        for (String path : new String[]{"/api/config","/api/admin/users"}) {
            req = new MockHttpServletRequest("GET",path);
            req.setCookies(new Cookie("ct_access",key));
            res = new MockHttpServletResponse();
            filter.doFilter(req,res,new MockFilterChain());
            assertEquals(path.contains("admin") ? 403 : 200,res.getStatus());
        }
    }
}
