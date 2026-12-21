package cn.campustrade.wallet;

import cn.campustrade.common.Api;
import cn.campustrade.model.Account;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@Profile("!prod & !preview & !railway")
@RestController
@Tag(name = "09 模拟钱包（无真实资金）")
@RequestMapping("/api/wallet")
public class WalletController {
    private final WalletService service;
    public WalletController(WalletService service) { this.service = service; }

    @Operation(summary = "本人可用余额、待结算收入和分页流水")
    @GetMapping
    public Api<WalletService.Summary> wallet(@AuthenticationPrincipal Account user,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="10") int size) {
        return Api.ok(service.summary(user.id, page, size));
    }

    @Operation(summary = "模拟充值 0.01 至 10000 元，网络重试沿用原请求号")
    @PostMapping("/top-ups")
    public Api<Void> topUp(@AuthenticationPrincipal Account user, @Valid @RequestBody WalletService.TopUp input) {
        service.topUp(user.id, input);
        return Api.ok(null);
    }

    @Operation(summary = "买家支付待面交订单，重复请求不重复扣款")
    @PostMapping("/payments/{id}")
    public Api<Void> pay(@AuthenticationPrincipal Account user, @PathVariable long id) {
        service.pay(user.id, id);
        return Api.ok(null);
    }

    @Operation(summary = "买家主动结束保护期，立即结算给卖家，后续不能再申请退款")
    @PostMapping("/payments/{id}/release")
    public Api<Void> release(@AuthenticationPrincipal Account user, @PathVariable long id) {
        service.release(user.id, id);
        return Api.ok(null);
    }
}
