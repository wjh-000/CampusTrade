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

    @Test void probeIdentifiesOnlyTheCurrentInstance() throws Exception {
        var other = new InvitationFilter(key, "jdbc:h2:mem:other", true);
        String first = probe(filter);
        assertEquals(first, probe(filter));
        assertNotEquals(first, probe(other));
        assertFalse(first.contains(key));
        assertEquals(first, java.util.UUID.fromString(first).toString());
    }

    private String probe(InvitationFilter target) throws Exception {
        var res = new MockHttpServletResponse();
        target.doFilter(new MockHttpServletRequest("GET","/invite/status"),res,new MockFilterChain());
        assertEquals(200,res.getStatus());
        assertEquals("no-store",res.getHeader("Cache-Control"));
        assertNull(res.getHeader("Set-Cookie"));
        return res.getContentAsString();
    }

    @Test void cacheOnlyFingerprintedAssets() throws Exception {
        for (String path : new String[]{"/assets/app-abcd1234.js","/assets/private.js","/api/photos/x","/api/me","/"}) {
            var req = new MockHttpServletRequest("GET",path);
            req.setCookies(new Cookie("ct_access",key));
            var res = new MockHttpServletResponse();
            filter.doFilter(req,res,new MockFilterChain());
            assertEquals(path.endsWith("abcd1234.js") ? "private, max-age=31536000, immutable" : "no-store",
                    res.getHeader("Cache-Control"));
        }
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
