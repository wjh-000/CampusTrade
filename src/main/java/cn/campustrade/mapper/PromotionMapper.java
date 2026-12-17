package cn.campustrade.mapper;

import cn.campustrade.model.Promotion;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;
import java.math.BigDecimal;
import java.util.List;

public interface PromotionMapper extends BaseMapper<Promotion> {
    record Offer(long id, long itemId, String title, long sellerId, BigDecimal price, int stock,
                 String kind, BigDecimal discount, BigDecimal minSpend, int remaining,
                 long startsAt, long endsAt, boolean held, boolean used) {}

    String VISIBLE = """
            FROM promotion p JOIN item i ON i.id=p.item_id JOIN account a ON a.id=i.seller_id
            LEFT JOIN promotion_holder h ON p.id=h.promotion_id AND h.buyer_id=#{buyer}
            WHERE p.ends_at>#{now} AND i.status='ACTIVE' AND a.enabled=TRUE
              AND (#{itemId} IS NULL OR p.item_id=#{itemId})
              AND (#{mine}=FALSE OR h.buyer_id IS NOT NULL)
            """;

    @Select("SELECT COUNT(*) " + VISIBLE)
    long countOffers(long buyer, Long itemId, boolean mine, long now);

    @Select("""
            SELECT p.id,p.item_id,i.title,i.seller_id,i.price,i.stock,p.kind,p.discount,p.min_spend,
                   p.remaining,p.starts_at,p.ends_at,(h.buyer_id IS NOT NULL) AS held,
                   (h.order_id IS NOT NULL) AS used
            """ + VISIBLE + """
            ORDER BY CASE WHEN h.buyer_id IS NOT NULL AND h.order_id IS NULL THEN 0 ELSE 1 END,
                     p.ends_at,p.id LIMIT #{size} OFFSET #{offset}
            """)
    List<Offer> offers(long buyer, Long itemId, boolean mine, long now, int size, long offset);

    @Select("SELECT COUNT(*) FROM promotion WHERE item_id=#{id} AND ends_at>#{now}")
    int countLive(long id, long now);

    @Select("SELECT * FROM promotion WHERE id=#{id} FOR UPDATE")
    Promotion lock(long id);

    @Update("""
            UPDATE promotion SET remaining=remaining-1
            WHERE id=#{id} AND remaining>0 AND starts_at<=#{now} AND ends_at>#{now}
            """)
    int take(long id, long now);

    @Update("UPDATE promotion SET remaining=remaining+1 WHERE id=#{id} AND remaining<quota")
    int release(long id);

    @Select("SELECT COUNT(*) FROM promotion_holder WHERE promotion_id=#{id} AND buyer_id=#{buyer}")
    int holds(long id, long buyer);

    @Insert("INSERT INTO promotion_holder(promotion_id,buyer_id,order_id) VALUES(#{id},#{buyer},#{order})")
    void hold(long id, long buyer, Long order);

    @Update("""
            UPDATE promotion_holder SET order_id=#{order}
            WHERE promotion_id=#{id} AND buyer_id=#{buyer} AND order_id IS NULL
            """)
    int redeem(long id, long buyer, long order);

    @Update("UPDATE promotion_holder SET order_id=NULL WHERE order_id=#{order}")
    int restoreCoupon(long order);

    @Delete("DELETE FROM promotion_holder WHERE order_id=#{order}")
    int restoreFlash(long order);

    @Insert("INSERT INTO order_promotion(order_id,promotion_id) VALUES(#{order},#{id})")
    void bind(long order, long id);

    @Select("SELECT promotion_id FROM order_promotion WHERE order_id=#{order}")
    Long chosen(long order);
}
