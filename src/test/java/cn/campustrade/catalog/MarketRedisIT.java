package cn.campustrade.catalog;

import cn.campustrade.mapper.ItemMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.util.List;

import static cn.campustrade.catalog.CacheRaceTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 用独立的 Redis 7 验证实际 Lua 和过期时间。显式指定 -Dtest=MarketRedisIT 执行。
 * 只允许本机临时服务的空 15 号库，不执行清库命令。
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MarketRedisIT {
    private static final String KEY = "ct:v1:item:71";
    private LettuceConnectionFactory factory;
    private StringRedisTemplate redis;

    @BeforeAll void open() {
        String port = System.getenv("CT_TEST_REDIS_PORT");
        assertNotNull(port, "请传入一次性 Redis 容器的本机端口 CT_TEST_REDIS_PORT");
        var config = new RedisStandaloneConfiguration("127.0.0.1", Integer.parseInt(port));
        config.setDatabase(15);
        factory = new LettuceConnectionFactory(config);
        factory.afterPropertiesSet();
        try (var connection = factory.getConnection()) {
            assertEquals(0L, connection.serverCommands().dbSize(), "仅可在空测试库运行");
        }
        redis = new StringRedisTemplate(factory);
    }

    @AfterAll void close() {
        if (factory != null) factory.destroy();
    }

    @AfterEach void clearTestKeys() {
        redis.delete(List.of(KEY, "ct:v1:hot"));
    }

    @Test void twoInstancesCannotRestoreStalePriceEvenAfterNewFill() throws Exception {
        var slow = mock(ItemMapper.class);
        var fresh = mock(ItemMapper.class);
        var pause = new Pause();
        when(slow.available(42L)).thenReturn(true);
        when(fresh.available(42L)).thenReturn(true);
        when(slow.selectById(71L)).thenAnswer(call -> pause.hold(item("100")));
        when(fresh.selectById(71L)).thenReturn(item("80"));
        var first = new MarketCache(slow, redis, new ObjectMapper(), true);
        var second = new MarketCache(fresh, redis, new ObjectMapper(), true);

        pause.overlap(() -> first.detail(71), () -> {
            // 另一实例遇到占位标记可直接查库，不会把标记解释成 JSON。
            assertEquals(new BigDecimal("80"), second.detail(71).price);
            assertTrue(redis.getExpire(KEY) <= 10 && redis.getExpire(KEY) > 0);
            commit(second);
            assertEquals(new BigDecimal("80"), second.detail(71).price);
        });
        assertEquals(new BigDecimal("80"), first.detail(71).price);
        verify(slow).selectById(71L);
        verify(fresh, times(2)).selectById(71L);
        assertEquals(1, first.snapshot().detail().discarded());
        assertEquals(0, first.snapshot().detail().errors() + second.snapshot().detail().errors());
        long ttl = redis.getExpire(KEY);
        assertTrue(ttl > 0 && ttl <= 330);
    }

    @Test void negativeEntryAndHotListHaveTheirOwnExpiryAndAreEvictedTogether() {
        var items = mock(ItemMapper.class);
        when(items.selectList(any())).thenReturn(List.of());
        var cache = new MarketCache(items, redis, new ObjectMapper(), true);
        assertNull(cache.detail(71));
        assertNull(cache.detail(71));
        assertEquals(1, cache.snapshot().detail().negativeHits());
        assertEquals("null", redis.opsForValue().get(KEY));
        assertTrue(redis.getExpire(KEY) > 0 && redis.getExpire(KEY) <= 20);
        assertTrue(cache.hot().isEmpty());
        assertTrue(redis.getExpire("ct:v1:hot") > 0 && redis.getExpire("ct:v1:hot") <= 90);
        commit(cache);
        assertFalse(redis.hasKey(KEY));
        assertFalse(redis.hasKey("ct:v1:hot"));
    }

    @Test void onlyCurrentOwnerMayPublishOrRelease() {
        var store = new MarketStore.Redis(redis);
        assertNull(store.claimOrRead(KEY, "a"));
        assertEquals("a", store.claimOrRead(KEY, "b"));
        store.invalidate(List.of(KEY));
        assertNull(store.claimOrRead(KEY, "b"));
        assertFalse(store.finish(KEY, "a", null, 0));
        assertFalse(store.finish(KEY, "a", "old", 20));
        assertEquals("b", store.read(KEY));
        assertTrue(store.finish(KEY, "b", null, 0));
        assertNull(store.read(KEY));
    }
}
