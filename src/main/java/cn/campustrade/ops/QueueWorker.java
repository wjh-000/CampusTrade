package cn.campustrade.ops;

import cn.campustrade.mapper.ItemMapper;
import cn.campustrade.order.OrderService;
import org.slf4j.*;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name="trade.queue",havingValue="true")
public class QueueWorker {
    private static final String NAME = "campus.delivery.v1";
    private static final Logger log = LoggerFactory.getLogger(QueueWorker.class);
    private final RabbitTemplate rabbit;
    private final JdbcTemplate db;
    private final Delivery delivery;
    private final OrderService orders;
    private final ItemMapper items;

    public QueueWorker(RabbitTemplate rabbit, JdbcTemplate db, Delivery delivery, OrderService orders, ItemMapper items) {
        this.rabbit = rabbit;
        this.db = db;
        this.delivery = delivery;
        this.orders = orders;
        this.items = items;
    }

    @Bean static Queue tasks() { return new Queue(NAME,true); }

    @Scheduled(fixedDelay=600)
    public void dispatch() {
        long now = System.currentTimeMillis();
        for (long id : db.queryForList("SELECT id FROM trade_task WHERE due_at<=? ORDER BY due_at,id LIMIT 50",Long.class,now)) {
            // 领取租期。断线或消费异常时任务留在数据库，到期可以重新投递。
            if (db.update("UPDATE trade_task SET due_at=?,attempts=attempts+1 WHERE id=? AND due_at<=?",now+15000,id,now)==0)
                continue;
            try {
                rabbit.convertAndSend(NAME,Long.toString(id));
            } catch (RuntimeException e) {
                log.warn("任务 {} 等待消息服务恢复",id);
                break;
            }
        }
    }

    @RabbitListener(queues=NAME)
    @Transactional
    public void consume(String message) {
        long id = Long.parseLong(message);
        var rows = db.queryForList("SELECT kind,target_id FROM trade_task WHERE id=? FOR UPDATE",id);
        if (rows.isEmpty()) return;
        long target = ((Number)rows.get(0).get("target_id")).longValue();
        long now = System.currentTimeMillis();
        if ("EXPIRE".equals(rows.get(0).get("kind"))) orders.expire(target,now);
        else {
            var item = items.lock(target);
            if (item!=null && item.stock>0 && "ACTIVE".equals(item.status) && items.available(item.sellerId))
                delivery.notifyBuyers(item,now);
        }
        // 通知和删除同事务。重复消息找不到该行，直接确认。
        db.update("DELETE FROM trade_task WHERE id=?",id);
    }
}
