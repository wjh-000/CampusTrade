package cn.campustrade.mapper;

import cn.campustrade.model.Account;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;

public interface AccountMapper extends BaseMapper<Account> {
    @Insert("INSERT INTO admin_action(actor,operation,created_at) VALUES(#{admin},#{operation},#{now})")
    void log(long admin,String operation,long now);

    default void audit(long admin,String operation) {
        log(admin,operation,System.currentTimeMillis());
    }

    // 同一买家并发提交时串行化幂等检查。不同买家不共用这把锁。
    @Select("SELECT * FROM account WHERE id=#{id} FOR UPDATE")
    Account lockBuyer(long id);
}
