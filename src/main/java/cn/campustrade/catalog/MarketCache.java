package cn.campustrade.catalog;

import cn.campustrade.mapper.ItemMapper;
import cn.campustrade.model.Item;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/** Cache Aside。缓存只服务展示，结算始终读取数据库。 */
@Component
public class MarketCache {
    private static final Logger log = LoggerFactory.getLogger(MarketCache.class);
    private static final String HOT = "ct:v1:hot";
    private final Object[] locks = java.util.stream.IntStream.range(0,64).mapToObj(i -> new Object()).toArray();
    private final Cache<Long,Boolean> retries = Caffeine.newBuilder().maximumSize(10000).build();
    private final ItemMapper items;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final boolean remote;
    private record Entry(String json, long until) {}
    private final Cache<String, Entry> local = Caffeine.newBuilder().maximumSize(2048)
            .expireAfterWrite(Duration.ofMinutes(10)).build();

    public MarketCache(ItemMapper items, StringRedisTemplate redis, ObjectMapper json,
                       @Value("${trade.redis}") boolean remote) {
        this.items = items;
        this.redis = redis;
        this.json = json;
        this.remote = remote;
    }

    private String key(long id) { return "ct:v1:item:" + id; }

    public Item detail(long id) {
        Item cached = load(key(id), new TypeReference<>() {}, 300, () -> {
            var item = items.selectById(id);
            if (item == null || !"ACTIVE".equals(item.status)) return null;
            items.attachImages(List.of(item));
            return item;
        });
        // 命中旧缓存也校验当前账号状态，覆盖提交和并发回填之间的时间窗口。
        return cached != null && items.available(cached.sellerId) ? cached : null;
    }

    public List<Item> hot() {
        List<Item> cached = load(HOT, new TypeReference<>() {}, 60, () -> items.selectList(new QueryWrapper<Item>()
                .eq("status", "ACTIVE").gt("stock", 0)
                .inSql("seller_id","SELECT id FROM account WHERE enabled=TRUE")
                .orderByDesc("sales", "id").last("LIMIT 6")));
        if (cached.isEmpty()) return cached;
        var active = items.activeSellers(cached.stream().map(i -> i.sellerId).distinct().toList());
        return cached.stream().filter(i -> active.contains(i.sellerId)).toList();
    }

    private <T> T load(String key, TypeReference<T> type, int ttl, Supplier<T> database) {
        try {
            String raw;
            if (remote) {
                raw = redis.opsForValue().get(key);
            } else {
                Entry entry = local.getIfPresent(key);
                raw = entry != null && entry.until > System.currentTimeMillis() ? entry.json : null;
            }
            // 字符串 "null" 表示短时空值命中，Java null 才表示键不存在。
            if (raw != null) return json.readValue(raw, type);
        } catch (Exception ex) {
            log.warn("缓存读取失败，回源数据库 {}", ex.getClass().getSimpleName());
            return database.get();
        }
        // 仅缓存未命中时按键分组串行重建，进入后再检查一次。
        synchronized (locks[Math.floorMod(key.hashCode(),locks.length)]) {
            try {
                Entry e = remote ? null : local.getIfPresent(key);
                String again = remote ? redis.opsForValue().get(key)
                        : e!=null && e.until>System.currentTimeMillis() ? e.json : null;
                if (again!=null) return json.readValue(again,type);
            } catch (Exception ignored) { return database.get(); }
            return refill(key,ttl,database);
        }
    }

    private <T> T refill(String key,int ttl,Supplier<T> database) {
        T result = database.get();
        int seconds = result == null ? 20 : ttl + ThreadLocalRandom.current().nextInt(31);
        try {
            String encoded = json.writeValueAsString(result);
            if (remote) redis.opsForValue().set(key, encoded, Duration.ofSeconds(seconds));
            else local.put(key, new Entry(encoded, System.currentTimeMillis() + seconds * 1000L));
        } catch (Exception ex) {
            log.warn("缓存回填失败 {}", ex.getClass().getSimpleName());
        }
        return result;
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=5000)
    public void retryEviction() {
        if (!remote) return;
        for (long id:retries.asMap().keySet().stream().limit(100).toList()) {
            try {
                redis.delete(List.of(key(id),HOT));
                retries.invalidate(id);
            } catch (RuntimeException e) { break; }
        }
    }

    // 事务回滚无需删缓存。提交后删除失败时由 TTL 限定旧数据的存活时间。
    public void evictOnCommit(long id) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                var keys = List.of(key(id), HOT);
                try {
                    if (remote) redis.delete(keys);
                    else local.invalidateAll(keys);
                } catch (RuntimeException ex) {
                    retries.put(id,true);
                    log.warn("商品 {} 缓存失效失败 {}", id, ex.getClass().getSimpleName());
                }
            }
        });
    }
}
