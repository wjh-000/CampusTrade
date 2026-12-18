package cn.campustrade.order;

import cn.campustrade.common.*;
import cn.campustrade.mapper.ItemMapper;
import cn.campustrade.model.*;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.*;

@Service
public class Bargains {
    public enum Action { COUNTER, ACCEPT, REJECT, WITHDRAW }
    public record Offer(@NotNull @Positive Long itemId,
                        @NotNull @Positive @Digits(integer=7,fraction=2) BigDecimal amount) {}
    public record Answer(@NotNull Action action, @NotNull @Min(0) Integer revision,
                         @Positive @Digits(integer=7,fraction=2) BigDecimal amount) {}
    public record Bid(long id, long itemId, String title, long sellerId, long buyerId, BigDecimal amount,
                      BigDecimal listPrice, String state, int revision, long expires, Long orderId) {}
    private static final long DAY = Duration.ofDays(1).toMillis();
    private static final String SELECT = """
            SELECT b.id,b.item_id,i.title,i.seller_id,b.buyer_id,b.amount,b.list_price,
            CASE WHEN b.state IN ('OFFER','COUNTER','AGREED') AND b.expires<=? THEN 'EXPIRED'
                 WHEN b.state IN ('OFFER','COUNTER','AGREED') AND b.list_price<>i.price THEN 'STALE'
                 ELSE b.state END AS state,b.revision,b.expires,b.order_id
            FROM trade_bid b JOIN item i ON i.id=b.item_id
            """;
    private static final RowMapper<Bid> ROW = DataClassRowMapper.newInstance(Bid.class);
    private final JdbcTemplate db;
    private final ItemMapper items;
    private final TradeNotices notices;

    public Bargains(JdbcTemplate db, ItemMapper items, TradeNotices notices) {
        this.db = db;
        this.items = items;
        this.notices = notices;
    }

    public Api.Page<Bid> list(long user, int page, int size) {
        String where = " WHERE b.buyer_id=? OR i.seller_id=?";
        return Api.page(page,size,() -> db.queryForObject(
                "SELECT COUNT(*) FROM trade_bid b JOIN item i ON i.id=b.item_id" + where,Long.class,user,user),
                limit -> db.query(SELECT + where + " ORDER BY b.id DESC " + limit,ROW,System.currentTimeMillis(),user,user));
    }

    private Bid get(long id) {
        return db.query(SELECT + " WHERE b.id=?",ROW,System.currentTimeMillis(),id)
                .stream().findFirst().orElseThrow(Problem::missing);
    }

    private void validate(Item item, BigDecimal amount) {
        if (item == null || !"ACTIVE".equals(item.status) || item.stock < 1 || !items.available(item.sellerId))
            throw Problem.conflict("商品暂不可议价");
        if (amount == null || amount.compareTo(item.price) >= 0) throw Problem.bad("报价需低于原价");
    }

    @Transactional
    public Bid open(long user, Offer offer) {
        Item item = items.lock(offer.itemId);
        validate(item,offer.amount);
        if (item.sellerId == user) throw Problem.bad("不能给自己的商品议价");
        long now = System.currentTimeMillis();
        if (db.queryForObject("""
                SELECT COUNT(*) FROM trade_bid WHERE item_id=? AND buyer_id=? AND expires>?
                AND state IN ('OFFER','COUNTER','AGREED') AND list_price=?
                """,Long.class,item.id,user,now,item.price) > 0) throw Problem.conflict("已有有效报价，请到我的议价查看");
        db.update("""
                INSERT INTO trade_bid(item_id,buyer_id,amount,list_price,state,revision,expires)
                VALUES(?,?,?,?,'OFFER',0,?)
                """, item.id,user,offer.amount,item.price,now+DAY);
        notices.item(item.sellerId,item.id,"收到报价 · " + item.title + "，请在我的议价处理");
        return get(db.queryForObject("SELECT MAX(id) FROM trade_bid WHERE item_id=? AND buyer_id=?",Long.class,item.id,user));
    }

    @Transactional
    public Bid answer(long user, long id, Answer answer) {
        Bid old = get(id);
        if (user != old.buyerId && user != old.sellerId) throw Problem.denied();
        Item item = items.lock(old.itemId);
        boolean seller = user == old.sellerId;
        if (!Set.of("OFFER","COUNTER").contains(old.state)) throw Problem.conflict("报价已结束或价格已变动");
        if (answer.action == Action.WITHDRAW) {
            if (seller) throw Problem.denied();
        } else if (seller != "OFFER".equals(old.state)) throw Problem.denied();
        String state = switch (answer.action) {
            case COUNTER -> {
                if (!seller) throw Problem.denied();
                validate(item,answer.amount);
                if (answer.amount.compareTo(old.amount) <= 0) throw Problem.bad("还价需高于买家报价");
                yield "COUNTER";
            }
            case ACCEPT -> {
                validate(item,old.amount);
                yield "AGREED";
            }
            case WITHDRAW -> "WITHDRAWN";
            case REJECT -> "REJECTED";
        };
        long now = System.currentTimeMillis();
        var amount = answer.action == Action.COUNTER ? answer.amount : old.amount;
        if (item.price.compareTo(old.listPrice) != 0 || answer.revision != old.revision || db.update("""
                UPDATE trade_bid SET amount=?,state=?,revision=revision+1,expires=?
                WHERE id=? AND revision=? AND expires>? AND state IN ('OFFER','COUNTER')
                """,amount,state,now+DAY,id,old.revision,now) != 1) throw Problem.conflict("报价已变动或到期，请刷新");
        notices.item(seller ? old.buyerId : old.sellerId,item.id,"议价更新 · " + item.title + "，请查看我的议价");
        return get(id);
    }

    public boolean matches(long order, Long bid) {
        return db.queryForList("SELECT id FROM trade_bid WHERE order_id=?",Long.class,order)
                .equals(bid == null ? List.of() : List.of(bid));
    }

    /** 先按原标价锁库存。总价只从服务端的双方协议取，绑定订单失败会回滚整个下单事务。 */
    void price(TradeOrder order, long id) {
        Bid bid = get(id);
        if (order.buyerId != bid.buyerId || order.itemId != bid.itemId) throw Problem.denied();
        if (!"AGREED".equals(bid.state) || order.unitPrice.compareTo(bid.listPrice) != 0)
            throw Problem.conflict("协议已使用、过期或标价已变化");
        order.total = bid.amount;
    }

    void bind(long order, long id) {
        if (db.update("""
                UPDATE trade_bid SET state='USED',revision=revision+1,order_id=?
                WHERE id=? AND state='AGREED' AND expires>? AND order_id IS NULL
                """,order,id,System.currentTimeMillis()) != 1) throw Problem.conflict("协议已使用或已过期");
    }
}
