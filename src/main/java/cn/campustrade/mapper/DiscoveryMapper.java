package cn.campustrade.mapper;

import cn.campustrade.model.Item;
import org.apache.ibatis.annotations.*;
import java.util.List;

public interface DiscoveryMapper {
    @Insert("""
        INSERT INTO item_visit(user_id,item_id,visited_at) VALUES(#{user},#{item},#{now})
        ON DUPLICATE KEY UPDATE visited_at=#{now}
        """)
    void remember(long user, long item, long now);

    @Delete("DELETE FROM item_visit WHERE user_id=#{user}")
    int clear(long user);

    @Select("""
        SELECT i.* FROM item_visit v JOIN item i ON i.id=v.item_id JOIN account a ON i.seller_id=a.id
        WHERE v.user_id=#{user} AND i.status='ACTIVE' AND a.enabled=TRUE
        ORDER BY v.visited_at DESC,v.item_id DESC LIMIT 40
        """)
    List<Item> recent(long user);

    // 按品类累加信号。重复打开同一详情不会刷分。无信号时按销量和新品排序。
    @Select("""
        SELECT i.* FROM item i JOIN account a ON a.id=i.seller_id
        LEFT JOIN (
            SELECT p.category,SUM(s.points) AS score FROM (
                SELECT item_id,1 AS points FROM item_visit WHERE user_id=#{user} AND visited_at>=#{since}
                UNION ALL SELECT item_id,3 FROM favorite WHERE user_id=#{user}
                UNION ALL SELECT COALESCE(l.item_id,o.item_id),5 FROM trade_order o
                LEFT JOIN bundle_purchase b ON b.order_id=o.id LEFT JOIN bundle_line l ON l.bundle_id=b.bundle_id
                WHERE o.buyer_id=#{user} AND o.status='COMPLETED'
            ) s JOIN item p ON p.id=s.item_id GROUP BY p.category
        ) affinity ON affinity.category=i.category
        LEFT JOIN (
            SELECT f.item_id,COUNT(DISTINCT f.user_id) AS votes FROM favorite f
            JOIN (SELECT DISTINCT theirs.user_id FROM favorite mine
                  JOIN favorite theirs ON mine.item_id=theirs.item_id
                  JOIN account u ON u.id=theirs.user_id AND u.enabled=TRUE
                  WHERE mine.user_id=#{user} AND theirs.user_id<>#{user}) peers ON peers.user_id=f.user_id
            WHERE NOT EXISTS (SELECT 1 FROM favorite me WHERE me.user_id=#{user} AND me.item_id=f.item_id)
            GROUP BY f.item_id
        ) social ON social.item_id=i.id
        LEFT JOIN item_visit v ON v.item_id=i.id AND v.user_id=#{user}
        WHERE i.status='ACTIVE' AND i.stock>0 AND a.enabled=TRUE AND i.seller_id<>#{user}
        ORDER BY COALESCE(affinity.score,0)+LEAST(COALESCE(social.votes,0),3)*2 DESC, CASE WHEN v.item_id IS NULL THEN 0 ELSE 1 END,
                 i.sales DESC,i.id DESC LIMIT 24
        """)
    List<Item> picks(long user, long since);
}
