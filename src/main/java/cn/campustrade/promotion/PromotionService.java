package cn.campustrade.promotion;

import cn.campustrade.common.*;
import cn.campustrade.mapper.*;
import cn.campustrade.model.*;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Objects;

@Service
public class PromotionService {
    public enum Kind { COUPON, FLASH }

    // 使用固定减免额，商品改价也不会改变承诺的减免，若低于门槛则拒绝核销。
    public record Create(@Positive long itemId, @NotNull Kind kind,
                         @NotNull @Positive @Digits(integer=7, fraction=2) BigDecimal discount,
                         @NotNull @PositiveOrZero @Digits(integer=7, fraction=2) BigDecimal minSpend,
                         @Min(1) @Max(999) int quota, @PositiveOrZero long startsAt,
                         @Positive long endsAt) {}

    private final FlashGate gate;
    private final PromotionMapper mapper;
    private final ItemMapper items;
    private final AccountMapper users;

    public PromotionService(PromotionMapper mapper, ItemMapper items, AccountMapper users, FlashGate gate) {
        this.gate = gate;
        this.mapper = mapper;
        this.items = items;
        this.users = users;
    }

    @Transactional
    public Promotion create(long seller, Create form) {
        Item item = items.lock(form.itemId);
        if (item == null) throw Problem.missing();
        if (item.sellerId != seller) throw Problem.denied();
        if (!"ACTIVE".equals(item.status) || item.stock == 0) throw Problem.conflict("请先上架并补足库存");
        long now = System.currentTimeMillis();
        long start = Math.max(form.startsAt, now);
        if (form.endsAt <= start || form.endsAt > now + Duration.ofDays(30).toMillis())
            throw Problem.bad("结束时间须晚于开始时间，并在未来 30 天内");
        if (form.discount.compareTo(item.price) >= 0) throw Problem.bad("优惠额须小于单价");
        if (form.kind == Kind.FLASH && (form.minSpend.signum() != 0 || form.quota > item.stock))
            throw Problem.bad("秒杀不设门槛，名额不能超过当前库存");
        if (form.minSpend.compareTo(item.price.multiply(BigDecimal.valueOf(Math.min(item.stock, 99)))) > 0)
            throw Problem.bad("当前库存无法达到使用门槛");
        if (mapper.countLive(item.id, now) >= 5) throw Problem.conflict("一件商品最多同时安排五场活动");
        Promotion p = new Promotion();
        p.itemId = item.id;
        p.kind = form.kind.name();
        p.discount = form.discount;
        p.minSpend = form.minSpend;
        p.remaining = p.quota = form.quota;
        p.startsAt = start;
        p.endsAt = form.endsAt;
        mapper.insert(p);
        return p;
    }

    public Api.Page<PromotionMapper.Offer> list(long buyer, Long itemId, boolean mine, int page, int size) {
        long now = System.currentTimeMillis();
        return Api.page(page, size, () -> mapper.countOffers(buyer, itemId, mine, now),
                ignored -> mapper.offers(buyer, itemId, mine, now, size, (long) (page - 1) * size));
    }

    @Transactional
    public void claim(long buyer, long id) {
        // 和下单遵循相同锁顺序，防止重复领取或跨商品抢占。
        if (!users.lockBuyer(buyer).enabled) throw Problem.denied();
        Promotion rule = mapper.selectById(id);
        if (rule == null) throw Problem.missing();
        Item item = items.lock(rule.itemId);
        if (item.sellerId == buyer) throw Problem.bad("不能领自己的优惠券");
        if (!"ACTIVE".equals(item.status) || !users.selectById(item.sellerId).enabled || item.stock == 0)
            throw Problem.conflict("商品暂不可购买");
        Promotion p = mapper.lock(id);
        if (!"COUPON".equals(p.kind)) throw Problem.bad("秒杀无需领券");
        if (mapper.holds(id, buyer) > 0) return;
        if (mapper.take(id, System.currentTimeMillis()) != 1) throw Problem.conflict("不在领券时间或已领完");
        mapper.hold(id, buyer, null);
    }

    public void preflight(Long id, long buyer) { gate.check(id,buyer); }

    public boolean matches(long order, Long requested) {
        return Objects.equals(mapper.chosen(order), requested);
    }

    /** 由下单事务调用。任何一步失败都会回滚库存、活动名额和订单。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public Promotion apply(TradeOrder order, Long id) {
        if (id == null) return null;
        Promotion p = mapper.lock(id);
        long now = System.currentTimeMillis();
        if (p == null || p.itemId != order.itemId) throw Problem.bad("该活动不适用于此商品");
        if (now < p.startsAt || now >= p.endsAt) throw Problem.conflict("活动尚未开始或已经结束");
        if (order.total.compareTo(p.minSpend) < 0 || order.total.compareTo(p.discount) <= 0)
            throw Problem.conflict("未满足优惠门槛或折后价无效");
        if ("FLASH".equals(p.kind)) {
            if (order.quantity != 1) throw Problem.bad("每人每场限抢一件");
            if (mapper.holds(id, order.buyerId) > 0 || mapper.take(id, now) != 1)
                throw Problem.conflict("名额已抢完或已参加过本场");
        }
        order.total = order.total.subtract(p.discount);
        return p;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void bind(TradeOrder order, Promotion rule) {
        if (rule == null) return;
        long id = rule.id;
        if ("FLASH".equals(rule.kind)) {
            mapper.hold(id, order.buyerId, order.id);
        } else if (mapper.redeem(id, order.buyerId, order.id) != 1) {
            throw Problem.conflict("请先领取优惠券，已使用的券不能重复抵扣");
        }
        mapper.bind(order.id, id);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void restore(long order) {
        Long id = mapper.chosen(order);
        if (id == null) return;
        boolean flash = "FLASH".equals(mapper.lock(id).kind);
        if (flash) gate.invalidate(id,true);
        int changed = flash ? mapper.restoreFlash(order) : mapper.restoreCoupon(order);
        if (changed != 1 || (flash && mapper.release(id) != 1))
            throw Problem.conflict("优惠回退失败，请稍后再试");
    }
}
