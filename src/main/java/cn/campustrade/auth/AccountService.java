package cn.campustrade.auth;

import cn.campustrade.common.Problem;
import cn.campustrade.mapper.AccountMapper;
import cn.campustrade.model.Account;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

@Service
public class AccountService {
    private final AccountMapper users;
    private final BCryptPasswordEncoder passwords;
    private final JwtEncoder encoder;

    public AccountService(AccountMapper users, BCryptPasswordEncoder passwords, JwtEncoder encoder) {
        this.users = users;
        this.passwords = passwords;
        this.encoder = encoder;
    }

    public Account create(String username, String password, String nickname, String campus, String role) {
        if (password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw Problem.bad("密码 UTF-8 长度不能超过 72 字节");
        }
        var user = new Account();
        user.username = username.toLowerCase(Locale.ROOT);
        user.passwordHash = passwords.encode(password);
        user.nickname = nickname.strip();
        user.campus = campus.strip();
        user.roleName = role;
        user.enabled = true;
        user.tokenVersion = 0;
        user.createdAt = System.currentTimeMillis();
        users.insert(user);
        return user;
    }

    public record Session(String token, Account user) {}

    Session login(String username, String password) {
        var user = users.selectOne(new QueryWrapper<Account>().eq("username", username.toLowerCase(Locale.ROOT)));
        if (user == null || !user.enabled || !passwords.matches(password, user.passwordHash)) {
            throw new Problem(401, "BAD_LOGIN", "账号、密码错误或账号已停用");
        }
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("campus-trade").subject(user.id.toString())
                .issuedAt(now).expiresAt(now.plus(2, ChronoUnit.HOURS)).claim("ver", user.tokenVersion).build();
        var params = JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims);
        return new Session(encoder.encode(params).getTokenValue(), user);
    }
}
