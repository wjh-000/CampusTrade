package cn.campustrade.catalog;

import cn.campustrade.mapper.ItemMapper;
import cn.campustrade.common.*;
import cn.campustrade.model.Item;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WaitList {
    private final JdbcTemplate db;
    private final ItemMapper items;
    private final TradeNotices notices;

    public WaitList(JdbcTemplate db, ItemMapper items, TradeNotices notices) {
        this.db = db;
        this.items = items;
        this.notices = notices;
    }

    public Api.Page<Item> browse(long user, Long seller, int page, int size) {
        var filter = new QueryWrapper<Item>().eq("status","ACTIVE")
                .inSql("seller_id","SELECT id FROM account WHERE enabled=TRUE");
        if (seller == null) filter.eq("stock",0).ne("seller_id",user);
        else filter.gt("stock",0).eq("seller_id",seller);
        return Api.page(page,size,() -> items.selectCount(filter),
                limit -> items.selectList(filter.orderByDesc("id").last(limit)));
    }

    public long position(long user, long item) {
        return db.queryForObject("""
                SELECT COUNT(*) FROM wait_entry WHERE item_id=? AND id<=
                (SELECT id FROM wait_entry WHERE item_id=? AND user_id=?)
                """, Long.class, item, item, user);
    }

    @Transactional
    public long join(long user, long item, boolean join) {
        var row = items.lock(item);
        if (row == null) throw Problem.missing();
        if (!join) db.update("DELETE FROM wait_entry WHERE item_id=? AND user_id=?",item,user);
        else {
            if (row.sellerId == user || !"ACTIVE".equals(row.status) || row.stock != 0 || !items.available(row.sellerId))
                throw Problem.conflict("仅能候补其他卖家已售罄的在架商品");
            if (position(user,item) == 0)
                db.update("INSERT INTO wait_entry(item_id,user_id) VALUES(?,?)",item,user);
        }
        return position(user,item);
    }

    /** 调用方已锁定商品。每恢复一件只提醒一人，通知和出队随库存事务一同提交。 */
    public void release(long item, int quantity) {
        var row = items.lock(item);
        if (!"ACTIVE".equals(row.status) || !items.available(row.sellerId)) return;
        var users = db.queryForList("""
                SELECT w.user_id FROM wait_entry w JOIN account a ON a.id=w.user_id
                WHERE w.item_id=? AND a.enabled=TRUE ORDER BY w.id LIMIT ? FOR UPDATE
                """, Long.class,item,quantity);
        for (long user : users) {
            db.update("DELETE FROM wait_entry WHERE item_id=? AND user_id=?",item,user);
            notices.item(user,item,"候补到货 · " + row.title + " 恢复库存，点击查看。提醒不锁库存");
        }
    }
}
