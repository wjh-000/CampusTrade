package cn.campustrade.mapper;

import cn.campustrade.model.Item;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;

public interface ItemMapper extends BaseMapper<Item> {
    @Select("SELECT * FROM item WHERE id=#{id} FOR UPDATE")
    Item lock(long id);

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
