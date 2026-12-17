package cn.campustrade.auth;

import cn.campustrade.common.Api;
import cn.campustrade.mapper.AccountMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.*;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.SecurityFilterChain;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;

@Configuration
@SecurityScheme(name = "Bearer", type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
@OpenAPIDefinition(info = @Info(title = "CampusTrade 校园交易", version = "1.0"),
        security = @SecurityRequirement(name = "Bearer"))
class SecurityConfig {
    @Bean
    BCryptPasswordEncoder passwords() { return new BCryptPasswordEncoder(); }

    @Bean
    SecretKey signingKey(@Value("${trade.jwt-secret}") String secret, @Value("${trade.seed}") boolean demo) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 && demo) bytes = new SecureRandom().generateSeed(32);
        if (bytes.length < 32) throw new IllegalStateException("JWT_SECRET 至少需要 32 字节");
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    JwtEncoder encoder(SecretKey key) { return new NimbusJwtEncoder(new ImmutableSecret<>(key)); }

    @Bean
    JwtDecoder decoder(SecretKey key) {
        var decoder = NimbusJwtDecoder.withSecretKey(key).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer("campus-trade"));
        return decoder;
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, AccountMapper accounts, ObjectMapper json) throws Exception {
        // 只接受 Authorization 头，不使用浏览器自动携带的 Cookie。
        http.csrf(csrf -> csrf.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(r -> r
                .requestMatchers("/api/auth/**", "/api/config").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/items", "/api/items/*", "/api/photos/*").permitAll()
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/**").authenticated()
                .anyRequest().permitAll())
            .exceptionHandling(e -> e
                .authenticationEntryPoint((req, res, ex) -> unauthorized(res, json))
                .accessDeniedHandler((req, res, ex) -> send(res, json, 403, "FORBIDDEN", "需要管理员权限")))
            .oauth2ResourceServer(o -> o
                .authenticationEntryPoint((req, res, ex) -> unauthorized(res, json))
                .jwt(j -> j.jwtAuthenticationConverter(jwt -> {
                    // 即便签名正确，也要防止禁用用户继续使用旧令牌。
                    var user = accounts.selectById(Long.parseLong(jwt.getSubject()));
                    if (user == null || !user.enabled || user.tokenVersion.longValue() != ((Number) jwt.getClaim("ver")).longValue()) {
                        throw new InvalidBearerTokenException("账号不可用");
                    }
                    return new UsernamePasswordAuthenticationToken(user, null,
                            List.of(new SimpleGrantedAuthority("ROLE_" + user.roleName)));
                })));
        return http.build();
    }

    private void unauthorized(HttpServletResponse res, ObjectMapper json) throws IOException {
        send(res, json, 401, "UNAUTHENTICATED", "请重新登录");
    }

    private void send(HttpServletResponse res, ObjectMapper json, int status, String code, String message)
            throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        json.writeValue(res.getOutputStream(), Api.error(code, message));
    }
}
