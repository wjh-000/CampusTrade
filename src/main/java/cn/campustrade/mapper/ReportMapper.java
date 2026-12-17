package cn.campustrade.mapper;

import cn.campustrade.model.ItemReport;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;

public interface ReportMapper extends BaseMapper<ItemReport> {
    @Select("SELECT * FROM item_report WHERE id=#{id} FOR UPDATE")
    ItemReport lock(long id);
}
