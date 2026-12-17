package cn.campustrade.mapper;

import org.apache.ibatis.annotations.*;
import java.util.List;

public interface ReviewMapper {
    record Stats(long count, int sumStars, int points) {}
    record Entry(int stars, String body, boolean asSeller, long createdAt) {}

    @Insert("""
        INSERT INTO trade_review(order_id,author_id,target_id,stars,body,created_at)
        VALUES(#{order},#{author},#{target},#{stars},#{body},#{now})
        """)
    void add(long order, long author, long target, int stars, String body, long now);

    // 从原始评分计算，避免积分字段和评价不同步。
    @Select("""
        SELECT COUNT(*) AS total, COALESCE(SUM(stars),0) AS sum_stars,
          COALESCE(SUM(CASE stars WHEN 5 THEN 2 WHEN 4 THEN 1 WHEN 3 THEN 0
                          WHEN 2 THEN -2 ELSE -4 END),0) AS points
        FROM trade_review WHERE target_id=#{user}
        """)
    Stats stats(long user);

    @Select("""
        SELECT r.stars,r.body,(o.seller_id=r.target_id) AS as_seller,r.created_at
        FROM trade_review r JOIN trade_order o ON o.id=r.order_id
        WHERE r.target_id=#{user} ORDER BY r.id DESC LIMIT #{size} OFFSET #{offset}
        """)
    List<Entry> received(long user, int size, int offset);
}
