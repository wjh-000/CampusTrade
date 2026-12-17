package cn.campustrade.mapper;

import cn.campustrade.model.Account;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;

public interface AccountMapper extends BaseMapper<Account> {
    // 同一买家并发提交时串行化幂等检查。不同买家不共用这把锁。
    @Select("SELECT * FROM account WHERE id=#{id} FOR UPDATE")
    Account lockBuyer(long id);
}
