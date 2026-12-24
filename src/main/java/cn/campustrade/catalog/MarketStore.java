package cn.campustrade.catalog;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.List;

/**
 * 同一缓存键只保存一种内容：商品 JSON、短时空值 "null"，或当前加载者的唯一标记。
 * 提交后删除该键，既能删除旧值也能撤销正在进行的回填。标记超时会自行消失。
 */
interface MarketStore {
    Duration LEASE = Duration.ofSeconds(10);

    String read(String key);

    /** 原子地返回现有内容。仅当成功放入自己的标记时返回 Java null。 */
    String claimOrRead(String key, String marker);

    /** 仅标记所有者能替换内容。value 为 null 时只清除自己的标记。 */
    boolean finish(String key, String marker, String value, int ttlSeconds);

    void invalidate(List<String> keys);

    final class Local implements MarketStore {
        private record Entry(String value, Duration lifetime) {}

        private final Cache<String, Entry> entries = Caffeine.newBuilder().maximumSize(2048)
                .expireAfter(Expiry.writing((String key, Entry entry) -> entry.lifetime()))
                .build();

        @Override public String read(String key) {
            Entry entry = entries.getIfPresent(key);
            return entry == null ? null : entry.value();
        }

        @Override public String claimOrRead(String key, String marker) {
            Entry previous = entries.asMap().putIfAbsent(key, new Entry(marker, LEASE));
            return previous == null ? null : previous.value();
        }

        @Override public boolean finish(String key, String marker, String value, int ttlSeconds) {
            var owner = new Entry(marker, LEASE);
            if (value == null) return entries.asMap().remove(key, owner);
            return entries.asMap().replace(key, owner, new Entry(value, Duration.ofSeconds(ttlSeconds)));
        }

        @Override public void invalidate(List<String> keys) {
            entries.invalidateAll(keys);
        }
    }

    final class Redis implements MarketStore {
        // 脚本只操作单个键。不能分两次发 GET 和 SET，否则二者之间仍可能发生失效。
        private static final DefaultRedisScript<String> CLAIM = new DefaultRedisScript<>("""
                local old = redis.call('GET', KEYS[1])
                if old then return old end
                redis.call('SET', KEYS[1], ARGV[1], 'EX', ARGV[2])
                return nil
                """, String.class);

        private static final DefaultRedisScript<Long> FINISH = new DefaultRedisScript<>("""
                if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
                if ARGV[2] == '' then return redis.call('DEL', KEYS[1]) end
                redis.call('SET', KEYS[1], ARGV[2], 'EX', ARGV[3])
                return 1
                """, Long.class);

        private final StringRedisTemplate client;

        Redis(StringRedisTemplate client) { this.client = client; }

        @Override public String read(String key) {
            return client.opsForValue().get(key);
        }

        @Override public String claimOrRead(String key, String marker) {
            return client.execute(CLAIM, List.of(key), marker, Long.toString(LEASE.toSeconds()));
        }

        @Override public boolean finish(String key, String marker, String value, int ttlSeconds) {
            return Long.valueOf(1).equals(client.execute(FINISH, List.of(key), marker,
                    value == null ? "" : value, Integer.toString(ttlSeconds)));
        }

        @Override public void invalidate(List<String> keys) {
            client.delete(keys);
        }
    }
}
