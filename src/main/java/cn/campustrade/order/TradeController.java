package cn.campustrade.order;

import cn.campustrade.common.*;
import cn.campustrade.mapper.NoticeMapper;
import cn.campustrade.support.SupportService;
import cn.campustrade.model.*;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@Tag(name = "04 订单和消息")
@RestController
@RequestMapping("/api")
public class TradeController {
    private static final String ACTION_HINT =
            "订单操作（action）请使用大写 ACCEPT（接单）、COMPLETE（确认收货）或 CANCEL（取消订单）";
    // 文档示例与参数校验共用操作提示，避免两处文案不一致。
    private static final String INVALID_ACTION =
            "{\"code\":\"INVALID\",\"message\":\"" + ACTION_HINT + "\",\"data\":null}";

    // 三种动作返回同一份订单结构。示例只替换最后的状态，编号和毫秒时间戳均为演示值。
    private static final String ORDER_PREFIX = """
            {"code":"OK","message":"成功","data":{
              "id":27,"buyerId":2,"sellerId":3,"itemId":12,"requestId":"example-order-27",
              "quantity":1,"title":"测试相机","cover":"0","location":"东门","unitPrice":19.90,"total":19.90,
              "createdAt":1760000000000,"updatedAt":1760000060000,"expiresAt":1760001800000,"status":
            """;

    private final OrderService service;
    private final NoticeMapper notices;
    private final MeetingService meetings;
    private final SupportService support;

    public TradeController(OrderService service, NoticeMapper notices, MeetingService meetings,
                           SupportService support) {
        this.support = support;
        this.meetings = meetings;
        this.service = service;
        this.notices = notices;
    }

    @Operation(summary="预订商品，可选用一场秒杀或一张已领优惠券",
            description="expectedPrice 是商品原单价，promotionId 可省略。议价时传 bidId，只允许单件且不能叠加活动。折后总额由服务端计算。重试使用相同请求号，改数量或活动需换号。")
    @PostMapping("/orders")
    public Api<TradeOrder> create(@AuthenticationPrincipal Account user,
                                  @Valid @RequestBody OrderService.Checkout request) {
        return Api.ok(service.place(user.id, request));
    }

    @GetMapping("/orders")
    public Api<Api.Page<TradeOrder>> list(@AuthenticationPrincipal Account user,
            @RequestParam(defaultValue="false") boolean selling, @RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="10") int size) {
        var result = service.list(user.id, selling, page, size);
        meetings.attach(result.rows());
        support.attach(user.id, result.rows());
        return Api.ok(result);
    }

    @Operation(summary = "提议或改约面交时间与地点，首次 version 为 0，之后传当前版本，meetAt 为毫秒时间戳")
    @PutMapping("/orders/{id}/meeting")
    public Api<Meeting> propose(@AuthenticationPrincipal Account user, @PathVariable long id,
                                @Valid @RequestBody MeetingService.Proposal proposal) {
        return Api.ok(meetings.propose(user.id, id, proposal));
    }

    @Operation(summary = "另一方确认当前版本的面交预约，不会自动确认收货")
    @PatchMapping("/orders/{id}/meeting")
    public Api<Meeting> confirm(@AuthenticationPrincipal Account user, @PathVariable long id,
                                @RequestParam int version) {
        return Api.ok(meetings.confirm(user.id, id, version));
    }

    @OrderChangeResponses
    @Operation(summary = "订单参与者接单、确认收货或取消订单",
        description = """
            使用登录令牌，无需请求体。400 按出错字段选择 id 或 action 示例。
            200 和 409 请选择与 action 同名的示例，403 共用一个示例。

            - ACCEPT 接单。仅卖家可对 PENDING（待接单）订单操作。服务器时间必须早于 expiresAt（毫秒时间戳）。
              恰好到期或已超时，即使仍显示待接单也返回 409。非卖家返回 403。
            - COMPLETE 确认收货。仅买家可对 ACCEPTED（已接单）订单操作。请在线下面交后确认，生成取货码后须先由卖家核验，成功后变为 COMPLETED（已完成）。
              对已存在的订单先检查身份，非买家返回 403。买家重复确认返回 409，尚未接单、已取消或已超时也返回 409。
            - CANCEL 取消。买卖双方都能取消 PENDING 或 ACCEPTED（待面交）的订单，成功后归还库存并通知双方。
              管理员处理他人订单请使用管理入口。取货码核验成功后仅管理员可以取消。
            """,
        responses = {
            @ApiResponse(responseCode = "200", description = "返回更新后的订单。data.status 分别为接单 ACCEPTED、确认收货 COMPLETED、取消 CANCELLED",
                content = @Content(mediaType = "application/json",
                    schema = @Schema(ref = "#/components/schemas/ApiTradeOrder"),
                    examples = {
                        @ExampleObject(name = "ACCEPT", summary = "ACCEPT 卖家接单", value = ORDER_PREFIX + "\"ACCEPTED\"}}"),
                        @ExampleObject(name = "COMPLETE", summary = "COMPLETE 买家确认收货", value = ORDER_PREFIX + "\"COMPLETED\"}}"),
                        @ExampleObject(name = "CANCEL", summary = "CANCEL 取消订单", value = ORDER_PREFIX + "\"CANCELLED\"}}")
                    })),
            @ApiResponse(responseCode = "400", description = "订单编号 id 应为整数，操作名 action 须大写。两项都填错时先检查 id。",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = Api.class),
                    examples = {
                        @ExampleObject(name = "id", summary = "订单编号格式错误",
                            description = "POST /api/orders/bad-id/CANCEL。请把 bad-id 换成下单返回的 data.id。",
                            value = OrderChangeResponses.INVALID_ID),
                        @ExampleObject(name = "action", summary = "操作名拼写错误或全为空格",
                            description = "POST /api/orders/27/accept。卖家接单请用 ACCEPT，27 为示例编号。",
                            value = INVALID_ACTION)
                    })),
            @ApiResponse(responseCode = "409", description = "订单已处理、接单超时或当前状态不支持此操作，请刷新后核对订单状态",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = Api.class),
                    examples = {
                        @ExampleObject(name = "ACCEPT", summary = "ACCEPT 超时或重复接单", value = """
                            {"code":"CONFLICT","message":"订单已处理或超时","data":null}
                            """),
                        @ExampleObject(name = "COMPLETE", summary = "COMPLETE 尚未接单、已取消、已超时或重复确认", value = """
                            {"code":"CONFLICT","message":"只有已接单的订单可以确认收货","data":null}
                            """),
                        @ExampleObject(name = "CANCEL", summary = "CANCEL 重复取消", value = OrderChangeResponses.CANCEL_CONFLICT)
                    })),
            @ApiResponse(responseCode = "403", description = "无权操作，例如非卖家接单、非买家确认收货或无关用户取消他人订单",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = Api.class),
                    examples = @ExampleObject(value = """
                        {"code":"FORBIDDEN","message":"没有操作权限","data":null}
                        """)))
        })
    @PostMapping("/orders/{id}/{action}")
    public Api<TradeOrder> change(@AuthenticationPrincipal Account user,
                                  @Parameter(description = "订单编号，取自下单结果的 data.id") @PathVariable long id,
                                  @Parameter(description = ACTION_HINT) @PathVariableHint(ACTION_HINT)
                                  @PathVariable OrderPolicy.Action action) {
        return Api.ok(service.change(id, user.id, false, action));
    }

    @GetMapping("/notices")
    public Api<Api.Page<Notice>> inbox(@AuthenticationPrincipal Account user,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="10") int size) {
        var where = new QueryWrapper<Notice>().eq("user_id", user.id);
        return Api.ok(Api.page(page, size, () -> notices.selectCount(where),
                limit -> notices.selectList(where.clone().orderByDesc("id").last(limit))));
    }

    @GetMapping("/notices/unread")
    public Api<Long> unread(@AuthenticationPrincipal Account user) {
        return Api.ok(notices.selectCount(new QueryWrapper<Notice>().eq("user_id", user.id).eq("seen", false)));
    }

    @PatchMapping("/notices/read")
    public Api<Integer> read(@AuthenticationPrincipal Account user, @RequestParam(required=false) Long id) {
        return Api.ok(notices.update(null, new UpdateWrapper<Notice>().eq("user_id", user.id)
                .eq(id != null, "id", id).eq("seen", false).set("seen", true)));
    }
}
