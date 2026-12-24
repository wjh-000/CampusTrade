package cn.campustrade.catalog;

import cn.campustrade.mapper.ItemMapper;
import cn.campustrade.model.Item;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/** Cache Aside。缓存只服务展示，结算始终读取数据库。 */
@Component
public class MarketCache {
    private static final Logger log = LoggerFactory.getLogger(MarketCache.class);
    private static final String HOT = "ct:v1:hot";
    private static final String LOADING = "@loading:";
    private final Object[] locks = IntStream.range(0, 64).mapToObj(i -> new Object()).toArray();
    private final Cache<Long, Object> retries = Caffeine.newBuilder().maximumSize(10000).build();
    private final ItemMapper items;
    private final ObjectMapper json;
    private final MarketStore store;
    private final long startedAt = System.currentTimeMillis();
    private final Counters detailStats = new Counters();
    private final Counters hotStats = new Counters();
    private final LongAdder evictionFailures = new LongAdder();
    private final LongAdder recovered = new LongAdder();

    public MarketCache(ItemMapper items, StringRedisTemplate redis, ObjectMapper json,
                       @Value("${trade.redis}") boolean remote) {
        this.items = items;
        this.json = json;
        this.store = remote ? new MarketStore.Redis(redis) : new MarketStore.Local();
    }

    private String key(long id) { return "ct:v1:item:" + id; }

    public Item detail(long id) {
        Item cached = load(key(id), new TypeReference<>() {}, 300, detailStats, () -> {
            var item = items.selectById(id);
            if (item == null || !"ACTIVE".equals(item.status)) return null;
            items.attachImages(List.of(item));
            return item;
        });
        // 命中摘要后仍校验卖家状态，停用账号的商品不能继续展示。
        return cached != null && items.available(cached.sellerId) ? cached : null;
    }

    public List<Item> hot() {
        List<Item> cached = load(HOT, new TypeReference<>() {}, 60, hotStats, () -> items.selectList(
                new QueryWrapper<Item>().eq("status", "ACTIVE").gt("stock", 0)
                        .inSql("seller_id", "SELECT id FROM account WHERE enabled=TRUE")
                        .orderByDesc("sales", "id").last("LIMIT 6")));
        if (cached.isEmpty()) return cached;
        var active = items.activeSellers(cached.stream().map(i -> i.sellerId).distinct().toList());
        return cached.stream().filter(i -> active.contains(i.sellerId)).toList();
    }

    private <T> T load(String key, TypeReference<T> type, int ttl, Counters stats, Supplier<T> database) {
        try {
            String raw = store.read(key);
            if (ready(raw)) return hit(raw, type, stats);
        } catch (RuntimeException | JsonProcessingException failure) {
            return fallback(stats, database, failure);
        }
        // 本机按键分组。命中不取锁，写事务也无需等待持锁的数据库慢查询。
        synchronized (locks[Math.floorMod(key.hashCode(), locks.length)]) {
            String marker = LOADING + UUID.randomUUID();
            String existing;
            try {
                existing = store.claimOrRead(key, marker);
                if (ready(existing)) return hit(existing, type, stats);
            } catch (RuntimeException | JsonProcessingException failure) {
                return fallback(stats, database, failure);
            }
            stats.loads.increment();
            // 其他实例正在加载，允许本请求查库，但不能覆盖其结果。
            if (existing != null) return database.get();

            T result;
            try {
                result = database.get();
            } catch (RuntimeException failure) {
                // 查询异常不缓存为空。释放失败时仍保留原始异常，标记有独立的过期时间。
                try {
                    store.finish(key, marker, null, 0);
                } catch (RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
            int seconds = result == null ? 20 : ttl + ThreadLocalRandom.current().nextInt(31);
            try {
                if (!store.finish(key, marker, json.writeValueAsString(result), seconds)) {
                    stats.discarded.increment();
                }
            } catch (RuntimeException | JsonProcessingException failure) {
                stats.errors.increment();
                log.warn("缓存回填失败 {}", failure.getClass().getSimpleName());
            }
            return result;
        }
    }

    private static boolean ready(String raw) {
        return raw != null && !raw.startsWith(LOADING);
    }

    private <T> T hit(String raw, TypeReference<T> type, Counters stats) throws JsonProcessingException {
        T value = json.readValue(raw, type);
        if (value == null) stats.negativeHits.increment();
        else stats.hits.increment();
        return value;
    }

    private <T> T fallback(Counters stats, Supplier<T> database, Exception failure) {
        stats.errors.increment();
        stats.loads.increment();
        log.warn("缓存读取失败，回源数据库 {}", failure.getClass().getSimpleName());
        return database.get();
    }

    @Scheduled(fixedDelay = 5000)
    public void retryEviction() {
        for (var task : retries.asMap().entrySet().stream().limit(100).toList()) {
            try {
                store.invalidate(List.of(key(task.getKey()), HOT));
                // 重试期间若同一商品又发生删除失败，保留新任务。
                if (retries.asMap().remove(task.getKey(), task.getValue())) recovered.increment();
            } catch (RuntimeException unavailable) {
                break;
            }
        }
    }

    public void evictOnCommit(long id) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try {
                    store.invalidate(List.of(key(id), HOT));
                } catch (RuntimeException failure) {
                    retries.put(id, new Object());
                    evictionFailures.increment();
                    log.warn("商品 {} 缓存失效失败 {}", id, failure.getClass().getSimpleName());
                }
            }
        });
    }

    // 只有详情和热榜两个维度，避免为每个商品或用户保留一组计数。
    public record Reads(long hits, long negativeHits, long loads, long discarded, long errors) {}
    public record Snapshot(String backend, long startedAt, long sampledAt, Reads detail, Reads hot,
                           long evictionFailures, long pendingEvictions, long recoveredEvictions) {}

    private static class Counters {
        final LongAdder hits = new LongAdder();
        final LongAdder negativeHits = new LongAdder();
        final LongAdder loads = new LongAdder();
        final LongAdder discarded = new LongAdder();
        final LongAdder errors = new LongAdder();

        Reads snapshot() {
            return new Reads(hits.sum(), negativeHits.sum(), loads.sum(), discarded.sum(), errors.sum());
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(store instanceof MarketStore.Redis ? "Redis" : "Caffeine",
                startedAt, System.currentTimeMillis(), detailStats.snapshot(), hotStats.snapshot(),
                evictionFailures.sum(), retries.asMap().size(), recovered.sum());
    }
}
