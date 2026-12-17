package cn.campustrade.mapper;

import org.apache.ibatis.annotations.*;
import java.math.BigDecimal;
import java.util.List;

public interface WalletMapper {
    record Entry(long id, Long orderId, String kind, BigDecimal amount, BigDecimal balanceAfter, long createdAt) {}
    record Payment(long orderId, String state, Long releaseAt) {}

    @Insert("INSERT INTO wallet(user_id,balance) VALUES(#{id},0) ON DUPLICATE KEY UPDATE balance=balance")
    void ensure(long id);

    @Select("SELECT balance FROM wallet WHERE user_id=#{id} FOR UPDATE")
    BigDecimal lock(long id);

    @Select("SELECT balance FROM wallet WHERE user_id=#{id}")
    BigDecimal balance(long id);

    @Update("UPDATE wallet SET balance=balance+#{amount} WHERE user_id=#{id} AND balance+#{amount}>=0")
    int adjust(long id, BigDecimal amount);

    @Insert("""
        INSERT INTO wallet_entry(user_id,order_id,kind,reference_key,amount,balance_after,created_at)
        VALUES(#{user},#{order},#{kind},#{key},#{amount},#{balance},#{now})
        """)
    void record(long user, Long order, String kind, String key, BigDecimal amount, BigDecimal balance, long now);

    @Select("""
        SELECT amount FROM wallet_entry WHERE user_id=#{user} AND kind='TOP_UP'
        AND reference_key=#{key} FOR UPDATE
        """)
    BigDecimal prior(long user, String key);

    @Select("SELECT COUNT(*) FROM wallet_entry WHERE user_id=#{user}")
    long count(long user);

    @Select("""
        SELECT id,order_id,kind,amount,balance_after,created_at FROM wallet_entry
        WHERE user_id=#{user} ORDER BY id DESC LIMIT #{size} OFFSET #{offset}
        """)
    List<Entry> entries(long user, int size, int offset);

    @Select("""
        SELECT COALESCE(SUM(o.total),0) FROM trade_order o JOIN payment p ON o.id=p.order_id
        WHERE o.seller_id=#{user} AND p.state IN ('HELD','PROTECTED','FROZEN')
        """)
    BigDecimal receivable(long user);

    @Insert("INSERT INTO payment(order_id,state,paid_at) VALUES(#{order},'HELD',#{now})")
    void hold(long order, long now);

    // 发起支付前已锁订单。这里查询可能不存在的支付记录，不再锁定空区间。
    @Select("SELECT COUNT(*) FROM payment WHERE order_id=#{id}")
    boolean exists(long id);

    @Select("SELECT order_id,state,release_at FROM payment WHERE order_id=#{id} FOR UPDATE")
    Payment lockPayment(long id);

    @Update("UPDATE payment SET state=#{next},release_at=#{due} WHERE order_id=#{id} AND state=#{expected}")
    int move(long id, String expected, String next, Long due);

    @Select("""
        SELECT order_id FROM payment WHERE state='PROTECTED' AND release_at<=#{now}
        ORDER BY release_at,order_id LIMIT 100
        """)
    List<Long> due(long now);
}
