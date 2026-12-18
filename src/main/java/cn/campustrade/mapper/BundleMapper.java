package cn.campustrade.mapper;

import cn.campustrade.model.GraduationBundle;
import cn.campustrade.model.GraduationBundle.Line;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;
import java.util.List;
import java.math.BigDecimal;

public interface BundleMapper extends BaseMapper<GraduationBundle> {
    @Select("SELECT * FROM graduation_bundle WHERE id=#{id} FOR UPDATE")
    GraduationBundle lock(long id);

    @Insert("""
        INSERT INTO bundle_line(bundle_id,item_id,title,price,cover)
        VALUES(#{bundleId},#{itemId},#{title},#{price},#{cover})
        """)
    void add(Line line);

    @Select("""
        <script>
        SELECT bundle_id,item_id,title,price,cover FROM bundle_line WHERE bundle_id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        ORDER BY bundle_id,item_id
        </script>
        """)
    List<Line> lines(List<Long> ids);

    // 卖家自己能看到已失效的组合并撤下。广场只展示每件都可购买且仍与快照相符的组合。
    String FILTER = """
        FROM graduation_bundle b JOIN account a ON a.id=b.seller_id AND a.enabled=TRUE
        WHERE (#{mine}=TRUE AND b.seller_id=#{user}) OR
          (#{mine}=FALSE AND b.state='OPEN' AND b.ends_at>#{now} AND NOT EXISTS (
             SELECT 1 FROM bundle_line l JOIN item i ON i.id=l.item_id
             WHERE l.bundle_id=b.id AND (i.status<>'ACTIVE' OR i.stock=0 OR i.price<>l.price
                  OR i.title<>l.title OR i.cover<>l.cover)))
        """;

    @Select("SELECT COUNT(*) " + FILTER)
    long count(long user, boolean mine, long now);

    @Select("SELECT b.* " + FILTER + " ORDER BY b.id DESC LIMIT #{size} OFFSET #{offset}")
    List<GraduationBundle> list(long user, boolean mine, long now, int size, int offset);

    @Update("UPDATE graduation_bundle SET state=#{target} WHERE id=#{id} AND state=#{previous}")
    int move(long id, String previous, String target);

    @Insert("INSERT INTO bundle_purchase(order_id,bundle_id) VALUES(#{order},#{bundle})")
    void bind(long order, long bundle);

    @Select("SELECT bundle_id FROM bundle_purchase WHERE order_id=#{order}")
    Long purchased(long order);

    record Purchased(long orderId, long bundleId, long itemId, String title, BigDecimal price, String cover) {}

    @Select("""
        <script>
        SELECT p.order_id,l.bundle_id,l.item_id,l.title,l.price,l.cover
        FROM bundle_purchase p JOIN bundle_line l ON l.bundle_id=p.bundle_id WHERE p.order_id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        ORDER BY p.order_id,l.item_id
        </script>
        """)
    List<Purchased> purchasedLines(List<Long> ids);
}
