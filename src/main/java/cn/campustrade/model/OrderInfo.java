package cn.campustrade.model;

/** 列表只携带状态和当前人的评价标志，凭证与争议内容须另外鉴权。 */
public record OrderInfo(long orderId, String payment, Long releaseAt, String serviceState, boolean reviewed,
                        String promotionKind, java.math.BigDecimal discount) {}
