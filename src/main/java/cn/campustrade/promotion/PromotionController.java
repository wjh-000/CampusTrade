package cn.campustrade.promotion;

import cn.campustrade.common.Api;
import cn.campustrade.mapper.PromotionMapper.Offer;
import cn.campustrade.model.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/promotions")
@Tag(name="商品优惠")
public class PromotionController {
    private final PromotionService service;

    public PromotionController(PromotionService service) {
        this.service = service;
    }

    @Operation(summary="卖家为自己的商品设置优惠券或限时秒杀", description="时间为毫秒时间戳，startsAt=0 表示立即开始。优惠金额按整单扣一次。")
    @PostMapping
    public Api<Promotion> create(@AuthenticationPrincipal Account user,
                                 @Valid @RequestBody PromotionService.Create form) {
        return Api.ok(service.create(user.id, form));
    }

    @Operation(summary="查看未结束的活动，可按商品或个人领取状态筛选")
    @GetMapping
    public Api<Api.Page<Offer>> offers(@AuthenticationPrincipal Account user,
            @RequestParam(required=false) Long itemId, @RequestParam(defaultValue="false") boolean mine,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="12") int size) {
        return Api.ok(service.list(user.id, itemId, mine, page, size));
    }

    @Operation(summary="领取单品券，重复领取同一张券不会多扣名额")
    @PutMapping("/{id}/claim")
    public Api<Boolean> claim(@AuthenticationPrincipal Account user, @PathVariable long id) {
        service.claim(user.id, id);
        return Api.ok(true);
    }
}
