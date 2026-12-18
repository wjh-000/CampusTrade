package cn.campustrade.order;

import cn.campustrade.catalog.WaitList;
import cn.campustrade.common.*;
import cn.campustrade.model.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api")
@Tag(name="议价、候补与线下面交")
public class ExchangeController {
    public record Digits(@NotNull @Pattern(regexp="[0-9]{8}") String digits) {}
    public record Change(@NotNull Handover.Extension action, @NotNull @Min(0) Integer revision) {}
    private final WaitList waiting;
    private final Handover handover;
    private final Bargains bids;

    public ExchangeController(WaitList waiting, Handover handover, Bargains bids) {
        this.waiting = waiting;
        this.handover = handover;
        this.bids = bids;
    }

    @Operation(summary="查询本人参与的议价，含失效、过期及成交记录")
    @GetMapping("/bids")
    public Api<Api.Page<Bargains.Bid>> list(@AuthenticationPrincipal Account user,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="10") int size) {
        return Api.ok(bids.list(user.id,page,size));
    }

    @Operation(summary="买家发起单件报价，有效期一天，不占库存")
    @PostMapping("/bids")
    public Api<Bargains.Bid> open(@AuthenticationPrincipal Account user, @Valid @RequestBody Bargains.Offer offer) {
        return Api.ok(bids.open(user.id,offer));
    }

    @Operation(summary="接受、拒绝、还价或撤回，必须携带当前 revision")
    @PatchMapping("/bids/{id}")
    public Api<Bargains.Bid> answer(@AuthenticationPrincipal Account user, @PathVariable long id,
                                    @Valid @RequestBody Bargains.Answer answer) {
        return Api.ok(bids.answer(user.id,id,answer));
    }

    @Operation(summary="查看可候补商品，传 seller 时改查该卖家有库存的在售商品")
    @GetMapping("/showcase")
    public Api<Api.Page<Item>> browse(@AuthenticationPrincipal Account user, @RequestParam(required=false) Long seller,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="12") int size) {
        return Api.ok(waiting.browse(user.id,seller,page,size));
    }

    @Operation(summary="候补位次，0 表示未加入")
    @GetMapping("/waiting/{item}")
    public Api<Long> position(@AuthenticationPrincipal Account user, @PathVariable long item) {
        return Api.ok(waiting.position(user.id,item));
    }

    @Operation(summary="加入或退出候补，join=false 表示退出")
    @PutMapping("/waiting/{item}")
    public Api<Long> join(@AuthenticationPrincipal Account user, @PathVariable long item, @RequestParam boolean join) {
        return Api.ok(waiting.join(user.id,item,join));
    }

    @Operation(summary="订单详情及时间线，仅买卖双方和管理员可见")
    @GetMapping("/orders/{id}")
    public Api<Handover.Detail> detail(@AuthenticationPrincipal Account user, @PathVariable long id) {
        return Api.ok(handover.detail(user,id));
    }

    @Operation(summary="申请或答复面交延期，双方确认后延长一天")
    @PatchMapping("/orders/{id}/extension")
    public Api<Void> extend(@AuthenticationPrincipal Account user, @PathVariable long id, @Valid @RequestBody Change change) {
        handover.extend(user.id,id,change.action,change.revision);
        return Api.ok(null);
    }

    @Operation(summary="买家生成五分钟有效的一次性取货码，重新生成使旧码失效")
    @PostMapping("/orders/{id}/pickup")
    public Api<Handover.Code> issue(@AuthenticationPrincipal Account user, @PathVariable long id) {
        return Api.ok(handover.issue(user.id,id));
    }

    @Operation(summary="卖家核验，错误返回 false，连续五次失败需重新生成")
    @PutMapping("/orders/{id}/pickup")
    public Api<Boolean> verify(@AuthenticationPrincipal Account user, @PathVariable long id,
                               @Valid @RequestBody Digits code) {
        return Api.ok(handover.verify(user.id,id,code.digits));
    }

    @Operation(summary="管理员查看最早逾期的 100 张待面交单")
    @GetMapping("/admin/overdue")
    public Api<List<Handover.Late>> late() { return Api.ok(handover.late()); }
}
