package cn.campustrade.mapper;

import cn.campustrade.model.Item;
import org.apache.ibatis.annotations.*;
import java.math.BigDecimal;
import java.util.List;

public interface CommunityMapper {
    record Seller(long id, String nickname, boolean verified, boolean following, long followers) {}
    record Want(long id, long buyerId, String nickname, String keyword, String category,
                BigDecimal budget, boolean active, long createdAt) {}

    String PROFILE = """
        SELECT a.id,a.nickname,(e.user_id IS NOT NULL) AS verified,(f.seller_id IS NOT NULL) AS following,
               (SELECT COUNT(*) FROM seller_follow x WHERE x.seller_id=a.id) AS followers
        FROM account a LEFT JOIN enrollment e ON a.id=e.user_id AND e.state='VERIFIED'
        LEFT JOIN seller_follow f ON a.id=f.seller_id AND f.follower_id=#{user}
        """;

    @Select(PROFILE + " WHERE a.id=#{seller} AND a.enabled=TRUE")
    Seller profile(long user, long seller);

    @Select(PROFILE + " WHERE f.seller_id IS NOT NULL ORDER BY f.created_at DESC,a.id DESC LIMIT #{size} OFFSET #{offset}")
    List<Seller> follows(long user, int size, int offset);

    @Select("SELECT COUNT(*) FROM seller_follow WHERE follower_id=#{user}")
    long followCount(long user);

    @Insert("""
        INSERT INTO seller_follow(follower_id,seller_id,created_at) VALUES(#{user},#{seller},#{now})
        ON DUPLICATE KEY UPDATE created_at=created_at
        """)
    void follow(long user, long seller, long now);

    @Delete("DELETE FROM seller_follow WHERE follower_id=#{user} AND seller_id=#{seller}")
    void unfollow(long user, long seller);

    @Insert("""
        INSERT INTO notice(user_id,item_id,body,seen,created_at)
        SELECT f.follower_id,#{item},#{body},FALSE,#{now} FROM seller_follow f
        JOIN account a ON a.id=f.follower_id AND a.enabled=TRUE WHERE f.seller_id=#{seller}
        """)
    void notifyFollowers(long seller, long item, String body, long now);

    @Insert("""
        INSERT INTO wanted(buyer_id,keyword,category,budget,created_at)
        VALUES(#{buyer},#{keyword},#{category},#{budget},#{now})
        """)
    void post(long buyer, String keyword, String category, BigDecimal budget, long now);

    @Update("UPDATE wanted SET active=FALSE WHERE id=#{id} AND active=TRUE AND (buyer_id=#{actor} OR #{admin}=TRUE)")
    int close(long id, long actor, boolean admin);

    String REQUEST = """
        SELECT w.id,w.buyer_id,a.nickname,w.keyword,w.category,w.budget,w.active,w.created_at
        """;
    String WANTS = """
        FROM wanted w JOIN account a ON a.id=w.buyer_id AND a.enabled=TRUE
        WHERE ((#{mine}=TRUE AND w.buyer_id=#{buyer}) OR (#{mine}=FALSE AND w.active=TRUE))
        """;

    @Select("SELECT COUNT(*) " + WANTS)
    long wantCount(long buyer, boolean mine);

    @Select(REQUEST + WANTS + " ORDER BY w.id DESC LIMIT #{size} OFFSET #{offset}")
    List<Want> wants(long buyer, boolean mine, int size, int offset);

    @Select(REQUEST + " FROM wanted w JOIN account a ON a.id=w.buyer_id WHERE w.id=#{id} AND a.enabled=TRUE")
    Want want(long id);

    // 同一人若有几条相似求购，一次上新仅发一条匹配通知。LOCATE 将 %、_ 当普通字符。
    @Insert("""
        INSERT INTO notice(user_id,item_id,body,seen,created_at)
        SELECT DISTINCT w.buyer_id,#{item.id},#{body},FALSE,#{now} FROM wanted w
        JOIN account a ON a.id=w.buyer_id AND a.enabled=TRUE
        WHERE w.active=TRUE AND w.category=#{item.category} AND w.budget>=#{item.price}
          AND (#{previous} IS NULL OR w.budget<#{previous})
          AND w.buyer_id<>#{item.sellerId} AND LOCATE(LOWER(w.keyword),LOWER(#{item.title}))>0
        """)
    void notifyWanted(Item item, BigDecimal previous, String body, long now);
}
