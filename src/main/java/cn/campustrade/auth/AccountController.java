package cn.campustrade.auth;

import cn.campustrade.common.Api;
import cn.campustrade.common.Problem;
import org.springframework.core.env.Environment;
import cn.campustrade.config.OrderTiming;
import cn.campustrade.config.ProfileGuard;
import cn.campustrade.mapper.AccountMapper;
import cn.campustrade.model.Account;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@Tag(name = "01 账户")
@RestController
@RequestMapping("/api")
public class AccountController {
    private final AccountService service;
    private final AccountMapper users;
    private final OrderTiming timing;
    private final boolean pilot;
    private final String registrationCode;

    public AccountController(AccountService service, AccountMapper users, OrderTiming timing, Environment env) {
        this.pilot = env.matchesProfiles("prod", "preview", "railway");
        this.registrationCode = ProfileGuard.requiresInvite(env) ? env.getRequiredProperty("REGISTRATION_CODE") : null;
        this.service = service;
        this.users = users;
        this.timing = timing;
    }

    // NotBlank 在不同校验器上对全角空格的判断有差异，资料必须至少包含一个非空白字符。
    private static final String VISIBLE = "(?s).*[^\\p{javaWhitespace}\\p{Z}].*";

    public record Register(@NotNull @Pattern(regexp = "[a-zA-Z0-9_]{3,24}") String username,
                           @NotBlank @Size(min=8, max=64) String password,
                           @NotNull @Pattern(regexp=VISIBLE) @Size(max=32) String nickname,
                           @NotNull @Pattern(regexp=VISIBLE) @Size(max=48) String campus,
                           @Size(max=64) String inviteCode) {}
    public record Login(@NotBlank @Size(max=32) String username, @NotBlank @Size(max=64) String password) {}
    public record Profile(@NotNull @Pattern(regexp=VISIBLE) @Size(max=32) String nickname,
                           @NotNull @Pattern(regexp=VISIBLE) @Size(max=48) String campus) {}

    // 只返回页面需要的公开字段，不直接序列化整组运行配置。
    @Value("${trade.invited:false}")
    private boolean invited;

    public record PublicConfig(boolean demo, int expireMinutes, boolean pilot, boolean inviteRequired) {}

    @GetMapping("/config")
    public Api<PublicConfig> config(@Value("${trade.seed}") boolean demo) {
        return Api.ok(new PublicConfig(demo && !invited, timing.expireMinutes(), pilot, registrationCode != null));
    }

    @PostMapping("/auth/register")
    public Api<Account> register(@Valid @RequestBody Register req) {
        // 注册码只限制新账号，不参与登录，也不进入用户表及公开配置。
        if (registrationCode != null && !registrationCode.equals(req.inviteCode())) {
            throw new Problem(403, "INVITE_REQUIRED", "请向邀请人获取有效的注册邀请码");
        }
        return Api.ok(service.create(req.username, req.password, req.nickname, req.campus, "USER"));
    }

    @PostMapping("/auth/login")
    public Api<AccountService.Session> login(@Valid @RequestBody Login req) {
        return Api.ok(service.login(req.username, req.password));
    }

    @GetMapping("/me")
    public Api<Account> me(@AuthenticationPrincipal Account user) { return Api.ok(user); }

    @PutMapping("/me")
    public Api<Account> update(@AuthenticationPrincipal Account user, @Valid @RequestBody Profile req) {
        users.update(null, new UpdateWrapper<Account>().eq("id", user.id)
                .set("nickname", req.nickname.strip()).set("campus", req.campus.strip()));
        return Api.ok(users.selectById(user.id));
    }

    @PostMapping("/me/logout")
    public Api<Void> logout(@AuthenticationPrincipal Account user) {
        users.update(null, new UpdateWrapper<Account>().eq("id", user.id).setSql("token_version=token_version+1"));
        return Api.ok(null);
    }
}
