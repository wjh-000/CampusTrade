package cn.campustrade.wallet;

import cn.campustrade.common.*;
import cn.campustrade.mapper.*;
import cn.campustrade.model.TradeOrder;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.math.BigDecimal;
import java.time.Duration;

/** 全部单位为模拟元。资金变更顺序固定为订单、支付记录、单个钱包，最后追加流水。 */
@Service
public class WalletService {
    public static final long PROTECTION = Duration.ofDays(7).toMillis();
    public record TopUp(@NotNull @DecimalMin("0.01") @DecimalMax("10000") @Digits(integer=5,fraction=2)
                        BigDecimal amount, @NotNull @Pattern(regexp="[a-zA-Z0-9_-]{8,64}") String requestId) {}
    public record Summary(BigDecimal balance, BigDecimal receivable, Api.Page<WalletMapper.Entry> entries) {}

    private final WalletMapper wallets;
    private final TradeOrderMapper orders;
    private final TradeNotices notices;

    public WalletService(WalletMapper wallets, TradeOrderMapper orders, TradeNotices notices) {
        this.wallets = wallets;
        this.orders = orders;
        this.notices = notices;
    }

    @Transactional(readOnly = true)
    public Summary summary(long user, int page, int size) {
        var balance = wallets.balance(user);
        var entries = Api.page(page, size, () -> wallets.count(user),
                limit -> wallets.entries(user, size, (page - 1) * size));
        return new Summary(balance == null ? BigDecimal.ZERO : balance, wallets.receivable(user), entries);
    }

    @Transactional
    public void topUp(long user, TopUp input) {
        wallets.ensure(user);
        var before = wallets.lock(user);
        var prior = wallets.prior(user, input.requestId);
        if (prior != null) {
            if (prior.compareTo(input.amount) != 0) throw Problem.conflict("该充值编号已用于其他金额");
            return;
        }
        book(user, null, "TOP_UP", input.requestId, input.amount, before);
    }

    @Transactional
    public void pay(long buyer, long id) {
        var order = orders.lock(id);
        if (order == null) throw Problem.missing();
        if (buyer != order.buyerId) throw Problem.denied();
        if (!"ACCEPTED".equals(order.status)) throw Problem.conflict("仅待面交订单支持模拟支付");
        if (wallets.exists(id)) return;
        // 不接收前端金额，以创建订单时保存的总价为准。
        wallets.hold(id, System.currentTimeMillis());
        transfer(buyer, order, "PAY", order.total.negate());
        notifyBoth(order, "已用模拟余额支付 ¥" + order.total.toPlainString() + "，面交时无需再次付款");
    }

    /** 被订单事务调用。取消原路退回，收货则开始观察期。旧订单没有支付记录。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void onOrderClosed(TradeOrder order) {
        var payment = wallets.lockPayment(order.id);
        if (payment == null) return;
        if ("COMPLETED".equals(order.status)) {
            move(order.id, "HELD", "PROTECTED", order.updatedAt + PROTECTION);
        } else {
            move(order.id, "HELD", "REFUNDED", null);
            transfer(order.buyerId, order, "REFUND", order.total);
            notices.send(order.buyerId, order.id, "取消订单，模拟款项已原路退回");
        }
    }

    @Transactional
    public void release(long user, long id) {
        var order = orders.lock(id);
        if (order == null) throw Problem.missing();
        if (order.buyerId != user) throw Problem.denied();
        if (!"COMPLETED".equals(order.status)) throw Problem.conflict("订单尚未完成");
        settle(order, "PROTECTED");
    }

    @Transactional
    public void releaseDue(long id, long now) {
        var order = orders.lock(id);
        var payment = wallets.lockPayment(id);
        if (order != null && payment != null && "PROTECTED".equals(payment.state())
                && payment.releaseAt() <= now && "COMPLETED".equals(order.status)) {
            settle(order, "PROTECTED");
        }
    }

    /** 调用方已锁定订单。线下面交可记录售后处理意见，但绝不生成模拟入账。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void freeze(TradeOrder order, long now) {
        var payment = wallets.lockPayment(order.id);
        if (payment == null) return;
        if (!"PROTECTED".equals(payment.state()) || payment.releaseAt() <= now) {
            throw Problem.conflict("该笔模拟支付已结束保护期");
        }
        move(order.id, "PROTECTED", "FROZEN", null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void resolve(TradeOrder order, boolean refund) {
        if (wallets.lockPayment(order.id) == null) return;
        if (refund) {
            move(order.id, "FROZEN", "REFUNDED", null);
            transfer(order.buyerId, order, "REFUND", order.total);
        } else {
            settle(order, "FROZEN");
        }
    }

    private void settle(TradeOrder order, String expected) {
        move(order.id, expected, "SETTLED", null);
        transfer(order.sellerId, order, "INCOME", order.total);
        notifyBoth(order, "模拟交易已结算，卖家余额已到账");
    }

    private void move(long id, String expected, String next, Long due) {
        if (wallets.move(id, expected, next, due) != 1) throw Problem.conflict("支付状态已变化，请刷新订单");
    }

    private void transfer(long user, TradeOrder order, String kind, BigDecimal amount) {
        wallets.ensure(user);
        book(user, order.id, kind, order.id.toString(), amount, wallets.lock(user));
    }

    private void book(long user, Long order, String kind, String key, BigDecimal amount, BigDecimal before) {
        if (wallets.adjust(user, amount) != 1) throw Problem.conflict("模拟余额不足，请先到我的钱包充值");
        wallets.record(user, order, kind, key, amount, before.add(amount), System.currentTimeMillis());
    }

    private void notifyBoth(TradeOrder order, String text) {
        notices.send(order.buyerId, order.id, text);
        notices.send(order.sellerId, order.id, text);
    }
}
