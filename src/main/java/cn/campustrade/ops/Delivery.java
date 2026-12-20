package cn.campustrade.ops;

import cn.campustrade.mapper.*;
import cn.campustrade.model.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class Delivery {
    private final JdbcTemplate db;
    private final CommunityMapper community;
    private final boolean queued;

    public Delivery(JdbcTemplate db, CommunityMapper community, @Value("${trade.queue:false}") boolean queued) {
        this.db = db;
        this.community = community;
        this.queued = queued;
    }

    // 与商品、订单同一事务，后台只投递已经提交的任务号。
    public void listed(Item item, long now) {
        if (queued) enqueue("LISTED",item.id,now);
        else notifyBuyers(item,now);
    }

    public void expiry(TradeOrder order) {
        if (queued) enqueue("EXPIRE",order.id,order.expiresAt);
    }

    private void enqueue(String kind, long id, long due) {
        db.update("INSERT INTO trade_task(kind,target_id,due_at) VALUES(?,?,?)",kind,id,due);
    }

    void notifyBuyers(Item item, long now) {
        String text = item.title + " · ¥" + item.price.toPlainString() + "（#" + item.id + "）";
        community.notifyFollowers(item.sellerId,item.id,"关注上新 · " + text,now);
        community.notifyWanted(item,null,"求购匹配 · " + text,now);
    }
}
