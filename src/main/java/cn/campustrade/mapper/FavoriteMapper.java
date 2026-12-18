package cn.campustrade.mapper;

import java.math.BigDecimal;
import org.apache.ibatis.annotations.*;
import java.util.List;

public interface FavoriteMapper {
    @Select("SELECT COUNT(*) FROM favorite WHERE user_id=#{user} AND item_id=#{item}")
    boolean contains(long user, long item);

    @Insert("INSERT INTO favorite(user_id,item_id) VALUES(#{user},#{item})")
    void add(long user, long item);

    @Delete("DELETE FROM favorite WHERE user_id=#{user} AND item_id=#{item}")
    void remove(long user, long item);

    @Select("SELECT COUNT(*) FROM favorite WHERE user_id=#{user}")
    long count(long user);

    record Row(long id, String status, String title, String cover, BigDecimal price, int stock) {}

    // 下架后保留可移除的占位，不再展示卖家修改后的非公开内容。
    @Select("""
        SELECT i.id, CASE WHEN a.enabled THEN i.status ELSE 'OFFLINE' END AS status,
          CASE WHEN a.enabled AND i.status='ACTIVE' THEN i.title ELSE '商品暂不可用' END AS title,
          CASE WHEN a.enabled AND i.status='ACTIVE' THEN i.cover ELSE NULL END AS cover,
          CASE WHEN a.enabled AND i.status='ACTIVE' THEN i.price ELSE NULL END AS price,
          CASE WHEN a.enabled AND i.status='ACTIVE' THEN i.stock ELSE 0 END AS stock
        FROM favorite f JOIN item i ON f.item_id=i.id JOIN account a ON i.seller_id=a.id
        WHERE f.user_id=#{user} ORDER BY f.id DESC LIMIT #{size} OFFSET #{offset}
        """)
    List<Row> list(long user, int size, int offset);

    @Insert("""
        INSERT INTO notice(user_id, item_id, body, seen, created_at)
        SELECT user_id, #{item}, #{body}, FALSE, #{now} FROM favorite WHERE item_id=#{item}
        """)
    int notifyDrop(long item, String body, long now);
}
