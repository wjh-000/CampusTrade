package cn.campustrade.ops;

import cn.campustrade.common.Api;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/admin")
public class Reconciliation {
    public record Report(long checkedAt,Map<String,Long> issues,long tasks,long retried) {}
    public record Action(long actor,String operation,long createdAt) {}
    private final JdbcTemplate db;
    private volatile Report snapshot;

    public Reconciliation(JdbcTemplate db) { this.db=db; }

    @GetMapping("/audit")
    public Api<Api.Page<Action>> actions(@RequestParam(defaultValue="1") int page) {
        return Api.ok(Api.page(page,20,()->count("SELECT COUNT(*) FROM admin_action"),
                limit->db.query("SELECT actor,operation,created_at FROM admin_action ORDER BY id DESC "+limit,
                        (rs,i)->new Action(rs.getLong(1),rs.getString(2),rs.getLong(3)))));
    }

    private long count(String sql) { return db.queryForObject(sql,Long.class); }

    @GetMapping("/checks")
    @Transactional(readOnly=true)
    public Api<Report> checks(@RequestParam(defaultValue="false") boolean refresh) {
        if (refresh || snapshot==null) inspect();
        return Api.ok(snapshot);
    }

    // 只读核对。订单、清仓明细、库存、资格和钱包使用同一事务快照，不擅自调账。
    @Scheduled(initialDelay=60000,fixedDelay=600000)
    @Transactional(readOnly=true)
    public void inspect() {
        var issues = new LinkedHashMap<String,Long>();
        issues.put("订单交接",count("""
            SELECT COUNT(*) FROM trade_order o LEFT JOIN handover h ON o.id=h.order_id
            WHERE (o.status='ACCEPTED' AND h.order_id IS NULL) OR (o.status<>'ACCEPTED' AND h.order_id IS NOT NULL)
            """));
        issues.put("库存与销量",count("""
            SELECT COUNT(*) FROM item i LEFT JOIN stock_supply s ON s.item_id=i.id
            LEFT JOIN (
              SELECT COALESCE(l.item_id,o.item_id) AS sku,SUM(o.quantity) AS used_units,
                SUM(CASE WHEN o.status='COMPLETED' THEN o.quantity ELSE 0 END) AS sold
              FROM trade_order o LEFT JOIN bundle_purchase b ON b.order_id=o.id
              LEFT JOIN bundle_line l ON l.bundle_id=b.bundle_id
              WHERE o.status IN ('PENDING','ACCEPTED','COMPLETED') GROUP BY COALESCE(l.item_id,o.item_id)
            ) x ON x.sku=i.id
            WHERE s.item_id IS NULL OR s.supplied<>i.stock+COALESCE(x.used_units,0) OR i.sales<>COALESCE(x.sold,0)
            """));
        issues.put("优惠券与秒杀",count("""
            SELECT COUNT(*) FROM promotion p WHERE p.remaining+
              (SELECT COUNT(*) FROM promotion_holder h WHERE h.promotion_id=p.id)<>p.quota
            """));
        issues.put("钱包余额",count("""
            SELECT COUNT(*) FROM wallet w WHERE w.balance<>COALESCE(
              (SELECT SUM(e.amount) FROM wallet_entry e WHERE e.user_id=w.user_id),0)
            """));
        snapshot = new Report(System.currentTimeMillis(),issues,count("SELECT COUNT(*) FROM trade_task"),
                count("SELECT COUNT(*) FROM trade_task WHERE attempts>1"));
        if (issues.values().stream().anyMatch(n->n>0))
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("交易核对发现异常 {}",issues);
    }
}
