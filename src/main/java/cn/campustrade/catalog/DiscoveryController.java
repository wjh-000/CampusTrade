package cn.campustrade.catalog;

import cn.campustrade.common.*;
import cn.campustrade.mapper.*;
import cn.campustrade.model.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.time.Duration;
import java.util.List;

@RestController
@RequestMapping("/api/me")
@Tag(name="个性化市集")
public class DiscoveryController {
    private final DiscoveryMapper discovery;
    private final ItemMapper items;

    public DiscoveryController(DiscoveryMapper discovery, ItemMapper items) {
        this.discovery = discovery;
        this.items = items;
    }

    @Operation(summary="更新自己的浏览足迹，重复访问只更新时间")
    @PutMapping("/history/{itemId}")
    public Api<Boolean> remember(@AuthenticationPrincipal Account user, @PathVariable long itemId) {
        Item item = items.selectById(itemId);
        if (item == null || !"ACTIVE".equals(item.status)) throw Problem.missing();
        if (item.sellerId.equals(user.id)) return Api.ok(false);
        discovery.remember(user.id, itemId, System.currentTimeMillis());
        return Api.ok(true);
    }

    @Operation(summary="最近浏览的 40 件在售商品")
    @GetMapping("/history")
    public Api<List<Item>> history(@AuthenticationPrincipal Account user) {
        return Api.ok(discovery.recent(user.id));
    }

    @Operation(summary="删除本人全部足迹，返回删除条数")
    @DeleteMapping("/history")
    public Api<Integer> clear(@AuthenticationPrincipal Account user) {
        return Api.ok(discovery.clear(user.id));
    }

    @Operation(summary="按近 30 天足迹、收藏和已完成订单推荐最多 24 件商品")
    @GetMapping("/recommendations")
    public Api<List<Item>> picks(@AuthenticationPrincipal Account user) {
        return Api.ok(discovery.picks(user.id, System.currentTimeMillis() - Duration.ofDays(30).toMillis()));
    }
}
