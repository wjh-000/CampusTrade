package cn.campustrade.promotion;

import cn.campustrade.common.Problem;
import cn.campustrade.mapper.PromotionMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;
import java.util.List;

/** Redis 只做短期资格预扣，最终库存仍由数据库条件更新裁决。 */
@Component
public class FlashGate {
    private static final DefaultRedisScript<Long> TAKE = new DefaultRedisScript<>("""
        local key=KEYS[1]
        if redis.call('EXISTS',key)==0 then
          redis.call('HSET',key,'left',ARGV[1])
          redis.call('EXPIRE',key,12)
        end
        if redis.call('HEXISTS',key,ARGV[2])==1 then return -1 end
        if tonumber(redis.call('HGET',key,'left'))<=0 then return 0 end
        redis.call('HINCRBY',key,'left',-1)
        redis.call('HSET',key,ARGV[2],1)
        return 1
        """,Long.class);
    private final PromotionMapper mapper;
    private final StringRedisTemplate redis;
    private final boolean enabled;

    public FlashGate(PromotionMapper mapper, StringRedisTemplate redis,@Value("${trade.redis}") boolean enabled) {
        this.mapper=mapper;
        this.redis=redis;
        this.enabled=enabled;
    }

    public void check(Long id,long user) {
        if (!enabled || id==null) return;
        var p=mapper.selectById(id);
        if (p==null || !"FLASH".equals(p.kind)) return;
        long now=System.currentTimeMillis();
        if (now<p.startsAt || now>=p.endsAt) throw Problem.conflict("活动尚未开始或已经结束");
        try {
            Long taken=redis.execute(TAKE,List.of("ct:flash:"+id),Integer.toString(p.remaining),"b"+user);
            if (taken!=null && taken!=1) throw Problem.conflict("名额已抢完或已参加过本场");
            invalidate(id,false);
        } catch (DataAccessException unavailable) {
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("秒杀预检不可用，回退到数据库");
        }
    }

    public void invalidate(long id,boolean onCommit) {
        if (!enabled) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if ((status==STATUS_COMMITTED)!=onCommit) return;
                try { redis.delete("ct:flash:"+id); }
                catch (DataAccessException ignored) { /* 短 TTL 会重新加载 */ }
            }
        });
    }
}
