package cn.campustrade.order;

import cn.campustrade.common.Api;
import cn.campustrade.model.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/bundles")
@Tag(name="毕业季清仓")
public class GraduationController {
    private final GraduationService graduation;
    private final OrderService orders;

    public GraduationController(GraduationService graduation, OrderService orders) {
        this.graduation = graduation;
        this.orders = orders;
    }

    @Operation(summary="选择本人 2 至 6 件在售商品，按统一面交地点和打包价发布")
    @PostMapping
    public Api<GraduationBundle> create(@AuthenticationPrincipal Account user,
            @Valid @RequestBody GraduationService.Pack form) {
        return Api.ok(graduation.create(user.id,form));
    }

    @Operation(summary="查看可购买清仓包，mine=true 显示本人发布记录")
    @GetMapping
    public Api<Api.Page<GraduationBundle>> list(@AuthenticationPrincipal Account user,
            @RequestParam(defaultValue="false") boolean mine, @RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="12") int size) {
        return Api.ok(graduation.list(user.id,mine,page,size));
    }

    @Operation(summary="卖家或管理员撤下尚未预订的清仓包")
    @DeleteMapping("/{id}")
    public Api<Boolean> close(@AuthenticationPrincipal Account user, @PathVariable long id) {
        graduation.close(id,user);
        return Api.ok(true);
    }

    @Operation(summary="整包购买，各单品扣一件并生成一张订单，不能叠加单品优惠")
    @PostMapping("/{id}/orders")
    public Api<TradeOrder> purchase(@AuthenticationPrincipal Account user, @PathVariable long id,
            @Valid @RequestBody GraduationService.Purchase form) {
        return Api.ok(orders.placeBundle(user.id,id,form));
    }
}
