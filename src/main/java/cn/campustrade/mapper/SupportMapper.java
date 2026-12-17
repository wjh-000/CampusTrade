package cn.campustrade.mapper;

import cn.campustrade.model.OrderInfo;
import org.apache.ibatis.annotations.*;
import java.util.List;
import java.math.BigDecimal;

public interface SupportMapper {
    record Ticket(long orderId, String title, BigDecimal total, long buyerId, long sellerId,
                  String payment, String reason, boolean hasProof, String state, String sellerReply,
                  String verdict, Long reviewerId, long createdAt, long updatedAt) {}
    record Proof(String mediaType, byte[] content) {}

    @Select("""
        <script>
        SELECT o.id,p.state,p.release_at,c.state AS service_state,(r.id IS NOT NULL) AS reviewed,
               promo.kind AS promotion_kind,promo.discount
        FROM trade_order o LEFT JOIN payment p ON p.order_id=o.id
        LEFT JOIN service_case c ON c.order_id=o.id
        LEFT JOIN trade_review r ON r.order_id=o.id AND r.author_id=#{user}
        LEFT JOIN order_promotion op ON op.order_id=o.id
        LEFT JOIN promotion promo ON promo.id=op.promotion_id
        WHERE o.id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
          AND (o.buyer_id=#{user} OR o.seller_id=#{user})
        </script>
        """)
    List<OrderInfo> facts(long user, List<Long> ids);

    @Insert("""
        INSERT INTO service_case(order_id,reason,has_proof,state,created_at,updated_at)
        VALUES(#{id},#{reason},#{proof},'OPEN',#{now},#{now})
        """)
    void create(long id, String reason, boolean proof, long now);

    @Insert("INSERT INTO case_proof(order_id,media_type,content) VALUES(#{id},#{type},#{bytes})")
    void saveProof(long id, String type, byte[] bytes);

    @Select("SELECT media_type,content FROM case_proof WHERE order_id=#{id}")
    Proof proof(long id);

    String DETAIL = """
        SELECT c.order_id,o.title,o.total,o.buyer_id,o.seller_id,p.state AS payment,c.reason,c.has_proof,
               c.state,c.seller_reply,c.verdict,c.reviewer_id,c.created_at,c.updated_at
        FROM service_case c JOIN trade_order o ON o.id=c.order_id LEFT JOIN payment p ON p.order_id=c.order_id
        """;

    @Select(DETAIL + " WHERE c.order_id=#{id}")
    Ticket detail(long id);

    @Select("SELECT COUNT(*) FROM service_case WHERE state IN ('OPEN','DISPUTED')")
    long count();

    @Select(DETAIL + " WHERE c.state IN ('OPEN','DISPUTED') ORDER BY c.updated_at,c.order_id LIMIT #{size} OFFSET #{offset}")
    List<Ticket> queue(int size, int offset);

    @Update("""
        UPDATE service_case SET state=#{state},seller_reply=#{reply},updated_at=#{now}
        WHERE order_id=#{id} AND state='OPEN'
        """)
    int respond(long id, String state, String reply, long now);

    @Update("""
        UPDATE service_case SET state=#{state},verdict=#{reason},reviewer_id=#{admin},updated_at=#{now}
        WHERE order_id=#{id} AND state IN ('OPEN','DISPUTED') AND updated_at=#{version}
        """)
    int decide(long id, String state, String reason, long admin, long version, long now);
}
