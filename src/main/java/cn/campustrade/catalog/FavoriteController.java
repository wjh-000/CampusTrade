package cn.campustrade.catalog;

import cn.campustrade.common.*;
import cn.campustrade.mapper.*;
import cn.campustrade.model.Account;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@Tag(name = "06 我的收藏")
@RestController
@RequestMapping("/api/favorites")
public class FavoriteController {
    private final ItemMapper items;
    private final FavoriteMapper favorites;

    public FavoriteController(ItemMapper items, FavoriteMapper favorites) {
        this.items = items;
        this.favorites = favorites;
    }

    @Operation(summary = "按收藏时间倒序查看，已下架的商品只显示占位")
    @GetMapping
    public Api<Api.Page<FavoriteMapper.Row>> list(@AuthenticationPrincipal Account user,
             @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="8") int size) {
        return Api.ok(Api.page(page, size, () -> favorites.count(user.id),
                limit -> favorites.list(user.id, size, (page - 1) * size)));
    }

    @Operation(summary = "查看本人是否已收藏")
    @GetMapping("/{id}")
    public Api<Boolean> contains(@AuthenticationPrincipal Account user, @PathVariable long id) {
        return Api.ok(favorites.contains(user.id, id));
    }

    @Operation(summary = "收藏并订阅降价提醒，重复请求不增加记录")
    @Transactional
    @PutMapping("/{id}")
    public Api<Boolean> save(@AuthenticationPrincipal Account user, @PathVariable long id) {
        // 与改价共用商品行锁，收藏和降价有明确的先后顺序。
        var item = items.lock(id);
        if (item == null || !"ACTIVE".equals(item.status)) throw Problem.missing();
        if (item.sellerId.equals(user.id)) throw Problem.bad("不能收藏自己的商品");
        if (!favorites.contains(user.id, id)) favorites.add(user.id, id);
        return Api.ok(true);
    }

    @Operation(summary = "移出收藏，同时取消之后的降价提醒")
    @Transactional
    @DeleteMapping("/{id}")
    public Api<Boolean> remove(@AuthenticationPrincipal Account user, @PathVariable long id) {
        items.lock(id);
        favorites.remove(user.id, id);
        return Api.ok(false);
    }
}
