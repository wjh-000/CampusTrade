package cn.campustrade.mapper;

import org.apache.ibatis.annotations.Select;
import java.math.BigDecimal;
import java.util.List;

public interface AssistantMapper {
    record Sample(String title, String quality, BigDecimal price, long sellerId) {}

    record Sale(String title,String quality,BigDecimal price,long sellerId,long soldAt) {}

    @Select("""
        SELECT o.title,COALESCE(s.quality,i.quality),o.total/o.quantity,o.seller_id,o.updated_at
        FROM trade_order o JOIN item i ON i.id=o.item_id
        LEFT JOIN order_condition s ON s.order_id=o.id
        LEFT JOIN bundle_purchase b ON b.order_id=o.id
        LEFT JOIN service_case c ON c.order_id=o.id
        WHERE o.status='COMPLETED' AND o.updated_at>=#{since} AND b.order_id IS NULL
          AND (c.state IS NULL OR c.state='REJECTED') AND COALESCE(s.category,i.category)=#{category} AND o.seller_id<>#{seller}
        ORDER BY o.updated_at DESC LIMIT 200
        """)
    List<Sale> sales(String category,long seller,long since);

    @Select("""
        SELECT i.title,i.quality,i.price,i.seller_id FROM item i JOIN account a ON a.id=i.seller_id
        WHERE i.category=#{category} AND i.status='ACTIVE' AND i.stock>0 AND a.enabled=TRUE AND i.seller_id<>#{seller}
        ORDER BY i.id DESC LIMIT 200
        """)
    List<Sample> samples(String category, long seller);
}
