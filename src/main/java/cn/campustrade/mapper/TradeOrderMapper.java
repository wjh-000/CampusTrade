package cn.campustrade.mapper;

import cn.campustrade.model.TradeOrder;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;

public interface TradeOrderMapper extends BaseMapper<TradeOrder> {
    @Select("SELECT * FROM trade_order WHERE id=#{id} FOR UPDATE")
    TradeOrder lock(long id);

    // 只允许预期状态推进，且过期订单不能再被卖家接单。
    @Update("""
        UPDATE trade_order SET status=#{target},updated_at=#{now}
        WHERE id=#{id} AND status=#{previous}
          AND (#{target} <> 'ACCEPTED' OR expires_at > #{now})
        """)
    int transition(long id, String previous, String target, long now);
}
