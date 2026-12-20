package cn.campustrade.mapper;

import cn.campustrade.model.Item;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;
import java.util.*;
import java.util.stream.Collectors;

public interface ItemMapper extends BaseMapper<Item> {
    @Select("SELECT * FROM item WHERE id=#{id} FOR UPDATE")
    Item lock(long id);

    @Select("SELECT COUNT(*) FROM account WHERE id=#{id} AND enabled=TRUE")
    boolean available(long id);

    @Select("SELECT id FROM item WHERE seller_id=#{seller}")
    List<Long> bySeller(long seller);

    @Select("""
        <script>
        SELECT id FROM account WHERE enabled=TRUE AND id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        </script>
        """)
    Set<Long> activeSellers(@Param("ids") List<Long> ids);

    @Update("""
        UPDATE trade_bid SET state='STALE', revision=revision+1
        WHERE item_id=#{id} AND state IN ('OFFER','COUNTER','AGREED') AND expires>#{now}
        """)
    void retireBids(long id, long now);

    @Insert("""
        INSERT INTO stock_supply(item_id,supplied) VALUES(#{id},#{delta})
        ON DUPLICATE KEY UPDATE supplied=supplied+#{delta}
        """)
    void supply(long id,int delta);

    @Insert("INSERT INTO order_condition(order_id,category,quality) VALUES(#{order},#{item.category},#{item.quality})")
    void snapshot(long order,Item item);

    record Image(long itemId, String imageId) {}

    @Select("""
        <script>
        SELECT item_id,image_id FROM item_image WHERE item_id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        ORDER BY item_id,position_no
        </script>
        """)
    List<Image> gallery(@Param("ids") Set<Long> ids);

    default void attachImages(List<Item> rows) {
        if (rows.isEmpty()) return;
        var byId = rows.stream().collect(Collectors.toMap(i -> i.id, i -> i));
        for (var image : gallery(byId.keySet())) byId.get(image.itemId).gallery.add(image.imageId);
    }

    @Delete("DELETE FROM item_image WHERE item_id=#{id}")
    void clearImages(long id);

    @Insert("INSERT INTO item_image(item_id,position_no,image_id) VALUES(#{id},#{position},#{image})")
    void addImage(long id, int position, String image);

    // 价格、上架状态和库存一起判断。以受影响行数决定是否抢到，避免先查再扣。
    @Update("""
        UPDATE item SET stock=stock-#{qty}, version=version+1, updated_at=#{now}
        WHERE id=#{id} AND status='ACTIVE' AND price=#{price} AND stock>=#{qty}
        """)
    int reserve(long id, int qty, java.math.BigDecimal price, long now);

    @Update("UPDATE item SET stock=stock+#{qty}, version=version+1, updated_at=#{now} WHERE id=#{id}")
    int release(long id, int qty, long now);

    @Update("UPDATE item SET sales=sales+#{qty}, version=version+1, updated_at=#{now} WHERE id=#{id}")
    int sold(long id, int qty, long now);
}
