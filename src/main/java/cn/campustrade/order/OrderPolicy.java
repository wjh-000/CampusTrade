package cn.campustrade.order;

import cn.campustrade.common.Problem;
import cn.campustrade.model.TradeOrder;

/** 面交规则独立于持久层，便于直接做单元测试。 */
public final class OrderPolicy {
    private OrderPolicy() {}

    public enum Action { ACCEPT, COMPLETE, CANCEL }

    public static String next(TradeOrder order, Action action, long actor, boolean admin, long now) {
        boolean buyer = order.buyerId == actor;
        boolean seller = order.sellerId == actor;
        boolean pending = "PENDING".equals(order.status);
        boolean accepted = "ACCEPTED".equals(order.status);
        return switch (action) {
            case ACCEPT -> {
                if (!seller) throw Problem.denied();
                if (!pending || order.expiresAt <= now) throw Problem.conflict("订单已处理或超时");
                yield "ACCEPTED";
            }
            case COMPLETE -> {
                if (!buyer) throw Problem.denied();
                if (!accepted) throw Problem.conflict("只有已接单的订单可以确认收货");
                yield "COMPLETED";
            }
            case CANCEL -> {
                if (!buyer && !seller && !admin) throw Problem.denied();
                if (!pending && !accepted) throw Problem.conflict("订单已结束");
                yield "CANCELLED";
            }
        };
    }
}
