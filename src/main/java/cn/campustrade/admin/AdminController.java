package cn.campustrade.admin;

import cn.campustrade.catalog.CatalogService;
import cn.campustrade.common.*;
import cn.campustrade.mapper.AccountMapper;
import cn.campustrade.model.*;
import cn.campustrade.order.*;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@Tag(name = "05 管理后台")
@RestController
@RequestMapping("/api/admin")
public class AdminController {
    private final AccountMapper users;
    private final CatalogService catalog;
    private final OrderService orders;

    public AdminController(AccountMapper users, CatalogService catalog, OrderService orders) {
        this.users = users;
        this.catalog = catalog;
        this.orders = orders;
    }

    @GetMapping("/users")
    public Api<Api.Page<Account>> list(@RequestParam(defaultValue="1") int page,
                                       @RequestParam(defaultValue="10") int size,
                                       @RequestParam(defaultValue="") String q,@RequestParam(required=false) Boolean enabled) {
        var filter = new QueryWrapper<Account>().eq(enabled!=null,"enabled",enabled);
        if (!q.isBlank()) filter.and(a -> a.like("username",q).or().like("nickname",q));
        return Api.ok(Api.page(page, size, () -> users.selectCount(filter),
                limit -> users.selectList(filter.orderByDesc("id").last(limit))));
    }

    @org.springframework.transaction.annotation.Transactional
    @PatchMapping("/users/{id}")
    public Api<Void> enable(@AuthenticationPrincipal Account actor, @PathVariable long id, @RequestParam boolean enabled) {
        int count = users.update(null, new UpdateWrapper<Account>().eq("id", id).ne("role_name", "ADMIN")
                .set("enabled", enabled).setSql("token_version=token_version+1"));
        if (count != 1) throw Problem.bad("用户不存在或属于管理账号");
        catalog.sellerChanged(id);
        users.audit(actor.id,(enabled?"启用":"停用")+"账号 #"+id);
        return Api.ok(null);
    }

    public record Batch(@jakarta.validation.constraints.Size(min=1,max=30)
                        @jakarta.validation.constraints.NotNull java.util.List<@jakarta.validation.constraints.NotNull Long> ids,
                        @jakarta.validation.constraints.NotNull Boolean enabled) {}

    @PostMapping("/users/batch")
    @org.springframework.transaction.annotation.Transactional
    public Api<Integer> batch(@AuthenticationPrincipal Account admin,@jakarta.validation.Valid @RequestBody Batch batch) {
        var ids = new java.util.TreeSet<>(batch.ids);
        for (long id:ids) enable(admin,id,batch.enabled);
        return Api.ok(ids.size());
    }

    @GetMapping("/items")
    public Api<Api.Page<Item>> items(@RequestParam(defaultValue="1") int page,
                                     @RequestParam(defaultValue="8") int size) {
        return Api.ok(catalog.search("", null, null, null, null, CatalogService.Sort.NEWEST, page, size, null, true));
    }

    @org.springframework.transaction.annotation.Transactional
    @PatchMapping("/items/{id}")
    public Api<Item> moderate(@AuthenticationPrincipal Account user, @PathVariable long id,
                              @RequestParam boolean active) {
        users.audit(user.id,(active?"恢复":"封禁")+"商品 #"+id);
        return Api.ok(catalog.status(user.id, id, true, active));
    }

    @GetMapping("/orders")
    public Api<Api.Page<TradeOrder>> orders(@RequestParam(defaultValue="1") int page,
                                           @RequestParam(defaultValue="10") int size) {
        return Api.ok(orders.list(null, false, page, size));
    }

    @OrderChangeResponses
    @Operation(summary = "管理员取消进行中的订单",
        description = """
            仅 ADMIN 可用。路径末尾固定为小写 cancel，无需请求体。
            可以取消他人的 PENDING（待接单）或 ACCEPTED（待面交）订单。成功后归还库存并通知双方。
            已完成、已取消或已超时的订单返回 409。
            """,
        responses = {
            @ApiResponse(responseCode = "200", description = "返回已取消的订单，data.status 为 CANCELLED",
                content = @Content(mediaType = "application/json",
                    schema = @Schema(ref = "#/components/schemas/ApiTradeOrder"))),
            @ApiResponse(responseCode = "400", description = "订单编号 id 应为整数。请将 /api/admin/orders/bad-id/cancel 中的 bad-id 换成管理列表中的订单编号，保留小写 cancel。",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = Api.class),
                    examples = @ExampleObject(value = OrderChangeResponses.INVALID_ID))),
            @ApiResponse(responseCode = "409", description = "订单已结束或状态刚发生变化，请刷新。示例为重复取消",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = Api.class),
                    examples = @ExampleObject(value = OrderChangeResponses.CANCEL_CONFLICT))),
            @ApiResponse(responseCode = "403", description = "已登录但不具备管理员角色",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = Api.class),
                    examples = @ExampleObject(value = """
                        {"code":"FORBIDDEN","message":"需要管理员权限","data":null}
                        """)))
        })
    @org.springframework.transaction.annotation.Transactional
    @PostMapping("/orders/{id}/cancel")
    public Api<TradeOrder> cancel(@AuthenticationPrincipal Account user,
                                 @Parameter(description = "管理列表中的订单编号") @PathVariable long id) {
        users.audit(user.id,"取消订单 #"+id);
        return Api.ok(orders.change(id, user.id, true, OrderPolicy.Action.CANCEL));
    }
}
