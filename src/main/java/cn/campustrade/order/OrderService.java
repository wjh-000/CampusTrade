package cn.campustrade.order;

import cn.campustrade.catalog.MarketCache;
import cn.campustrade.wallet.WalletService;
import cn.campustrade.promotion.PromotionService;
import cn.campustrade.common.*;
import cn.campustrade.config.OrderTiming;
import cn.campustrade.mapper.*;
import cn.campustrade.model.*;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;

@Service
public class OrderService {
    private final AccountMapper users;
    private final TradeOrderMapper orders;
    private final ItemMapper items;
    private final NoticeMapper notices;
    private final MarketCache cache;
    private final WalletService wallet;
    private final PromotionService promotions;
    private final GraduationService graduation;
    private final cn.campustrade.ops.Delivery delivery;
    private final long ttl;
    private final Bargains bids;
    private final Handover handover;
    private final cn.campustrade.catalog.WaitList waiting;

    public OrderService(AccountMapper users, TradeOrderMapper orders, ItemMapper items,
                        NoticeMapper notices, MarketCache cache, OrderTiming timing, WalletService wallet,
                        PromotionService promotions, GraduationService graduation, Bargains bids,
                        Handover handover, cn.campustrade.catalog.WaitList waiting, cn.campustrade.ops.Delivery delivery) {
        this.delivery = delivery;
        this.bids = bids;
        this.handover = handover;
        this.waiting = waiting;
        this.graduation = graduation;
        this.promotions = promotions;
        this.wallet = wallet;
        this.users = users;
        this.orders = orders;
        this.items = items;
        this.notices = notices;
        this.cache = cache;
        this.ttl = timing.ttlMillis();
    }

    public record Checkout(@NotNull @Positive Long itemId, @Min(1) @Max(99) int quantity,
                           @NotNull @DecimalMin("0.01") @Digits(integer=7, fraction=2) BigDecimal expectedPrice,
                           @NotNull @Pattern(regexp="[a-zA-Z0-9_-]{8,64}") String requestId,
                           @Positive Long promotionId, @Positive Long bidId) {
        public Checkout(Long itemId, int quantity, BigDecimal expectedPrice, String requestId, Long promotionId) {
            this(itemId,quantity,expectedPrice,requestId,promotionId,null);
        }
        public Checkout(Long itemId, int quantity, BigDecimal expectedPrice, String requestId) {
            this(itemId, quantity, expectedPrice, requestId, null);
        }
    }

    @Transactional
    public TradeOrder place(long buyer, Checkout req) {
        var prior = prior(buyer,req.requestId);
        if (prior != null) {
            if (graduation.purchased(prior.id) != null || !prior.itemId.equals(req.itemId) || prior.quantity != req.quantity
                    || prior.unitPrice.compareTo(req.expectedPrice) != 0
                    || !bids.matches(prior.id,req.bidId) || !promotions.matches(prior.id, req.promotionId)) {
                throw Problem.conflict("相同请求号不能用于不同订单");
            }
            return prior;
        }
        promotions.preflight(req.promotionId,buyer);
        // 锁住将被快照的那一行，避免同价编辑导致名称、地点与扣减时不一致。
        Item item = items.lock(req.itemId);
        if (item == null || !"ACTIVE".equals(item.status)) throw Problem.missing();
        if (item.sellerId == buyer) throw Problem.bad("不能购买自己的商品");
        if (!users.selectById(item.sellerId).enabled) throw Problem.conflict("卖家已停用");
        long now = System.currentTimeMillis();
        if (items.reserve(item.id, req.quantity, req.expectedPrice, now) != 1) {
            throw Problem.conflict("库存不足或价格已变动，请刷新");
        }
        var order = new TradeOrder();
        order.itemId = item.id;
        order.buyerId = buyer;
        order.sellerId = item.sellerId;
        order.requestId = req.requestId;
        order.quantity = req.quantity;
        order.title = item.title;
        order.location = item.location;
        order.cover = item.cover;
        order.unitPrice = item.price;
        order.total = item.price.multiply(BigDecimal.valueOf(req.quantity));
        order.status = "PENDING";
        order.createdAt = order.updatedAt = now;
        order.expiresAt = now + ttl;
        if (req.bidId != null) {
            if (req.quantity != 1 || req.promotionId != null) throw Problem.bad("议价仅限单件，不可叠加优惠");
            bids.price(order,req.bidId);
        }
        Promotion rule = promotions.apply(order, req.promotionId);
        orders.insert(order);
        delivery.expiry(order);
        items.snapshot(order.id,item);
        promotions.bind(order, rule);
        if (req.bidId != null) bids.bind(order.id,req.bidId);
        announce(order, "已下单，等待卖家接单");
        cache.evictOnCommit(item.id);
        return order;
    }

    // 两种下单入口共用同一买家锁和请求号空间，禁止重试时把清仓包替换成第一件单品。
    private TradeOrder prior(long buyer, String requestId) {
        Account account = users.lockBuyer(buyer);
        if (account == null || !account.enabled) throw Problem.denied();
        return orders.selectOne(new QueryWrapper<TradeOrder>()
                .eq("buyer_id", buyer).eq("request_id", requestId));
    }

    @Transactional
    public TradeOrder placeBundle(long buyer, long id, GraduationService.Purchase req) {
        TradeOrder previous = prior(buyer,req.requestId());
        if (previous != null) {
            if (!Long.valueOf(id).equals(graduation.purchased(previous.id))
                    || previous.total.compareTo(req.expectedTotal()) != 0)
                throw Problem.conflict("相同请求号不能用于不同订单");
            graduation.attach(java.util.List.of(previous));
            return previous;
        }
        TradeOrder order = graduation.reserve(buyer,id,req);
        order.status = "PENDING";
        order.updatedAt = order.createdAt = System.currentTimeMillis();
        order.expiresAt = order.createdAt + ttl;
        orders.insert(order);
        delivery.expiry(order);
        graduation.bind(order.id,id);
        announce(order,"已整包预订，等待接单");
        return order;
    }

    @Transactional
    public TradeOrder change(long id, long actor, boolean admin, OrderPolicy.Action action) {
        var order = orders.lock(id);
        if (order == null) throw Problem.missing();
        long now = System.currentTimeMillis();
        String target = OrderPolicy.next(order, action, actor, admin, now);
        return apply(order, target, now, admin);
    }

    /** 每张过期单独立提交，避免一批中某张被抢先处理影响其他订单。 */
    @Transactional
    public void expire(long id, long now) {
        var order = orders.lock(id);
        if (order != null && "PENDING".equals(order.status) && order.expiresAt <= now) {
            apply(order, "EXPIRED", now, false);
        }
    }

    private TradeOrder apply(TradeOrder order, String target, long now, boolean admin) {
        handover.transition(order,target,now,admin);
        // 同时取消、确认或超时，只有成功更新状态的事务能改变库存及发送通知。
        if (orders.transition(order.id, order.status, target, now) != 1) {
            throw Problem.conflict("订单状态已变化，请刷新");
        }
        order.status = target;
        order.updatedAt = now;
        String message = switch (target) {
            case "CANCELLED", "EXPIRED" -> {
                if (!graduation.finish(order.id,false,now)) {
                    if (items.release(order.itemId, order.quantity, now) != 1) throw Problem.missing();
                    promotions.restore(order.id);
                    waiting.release(order.itemId,order.quantity);
                }
                yield "EXPIRED".equals(target) ? "已超时，库存已释放" : "已取消，库存已释放";
            }
            case "COMPLETED" -> {
                if (!graduation.finish(order.id,true,now) && items.sold(order.itemId, order.quantity, now) != 1)
                    throw Problem.missing();
                yield "买家已确认收货，交易完成";
            }
            case "ACCEPTED" -> "卖家已接单，请在 " + order.location + " 面交";
            default -> throw new IllegalStateException("未知目标状态");
        };
        if (!"ACCEPTED".equals(target)) wallet.onOrderClosed(order);
        announce(order, message);
        cache.evictOnCommit(order.itemId);
        return order;
    }

    private void announce(TradeOrder order, String message) {
        for (long recipient : new long[]{order.buyerId, order.sellerId}) {
            var notice = new Notice();
            notice.userId = recipient;
            notice.orderId = order.id;
            notice.body = "订单 #" + order.id + " · " + order.title + " " + message;
            notice.seen = false;
            notice.createdAt = order.updatedAt;
            notices.insert(notice);
        }
    }

    public Api.Page<TradeOrder> list(Long user, boolean selling, int page, int size) {
        var filter = new QueryWrapper<TradeOrder>();
        if (user != null) filter.eq(selling ? "seller_id" : "buyer_id", user);
        // filter 仅属于本次调用。Api.page 先同步统计，取列表时才在原条件上追加排序和分页。
        var result = Api.page(page, size, () -> orders.selectCount(filter),
                limit -> orders.selectList(filter.orderByDesc("id").last(limit)));
        graduation.attach(result.rows());
        return result;
    }
}
