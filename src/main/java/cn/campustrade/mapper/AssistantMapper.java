package cn.campustrade.mapper;

import org.apache.ibatis.annotations.Select;
import java.math.BigDecimal;
import java.util.List;

public interface AssistantMapper {
    record Sample(String title, String quality, BigDecimal price, long sellerId) {}

    @Select("""
        SELECT i.title,i.quality,i.price,i.seller_id FROM item i JOIN account a ON a.id=i.seller_id
        WHERE i.category=#{category} AND i.status='ACTIVE' AND i.stock>0 AND a.enabled=TRUE AND i.seller_id<>#{seller}
        ORDER BY i.id DESC LIMIT 200
        """)
    List<Sample> samples(String category, long seller);
}
