package cn.campustrade.catalog;

import cn.campustrade.mapper.ItemMapper;
import cn.campustrade.model.Item;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.*;
import java.util.stream.IntStream;

import static cn.campustrade.catalog.CacheRaceTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarketCacheTest {
    private final ItemMapper items = mock(ItemMapper.class);
    private final MarketCache cache = new MarketCache(items, null, new ObjectMapper(), false);

    @Test void concurrentColdReadersLoadOneItemSnapshot() throws Exception {
        int clients = 32;
        var gate = new CyclicBarrier(clients);
        var workers = Executors.newFixedThreadPool(clients);
        when(items.selectById(71L)).thenReturn(item("80"));
        when(items.available(42L)).thenReturn(true);
        try {
            var requests = IntStream.range(0, clients).mapToObj(i -> workers.submit(() -> {
                gate.await(15, TimeUnit.SECONDS);
                return cache.detail(71);
            })).toList();
            for (Future<Item> result : requests) {
                assertEquals(new BigDecimal("80"), result.get(15, TimeUnit.SECONDS).price);
            }
        } finally {
            workers.shutdownNow();
        }
        verify(items).selectById(71L);
        // 对账号可见性的独立检查每次都做，不能把本实验描述成“32 次访问只有一条 SQL”。
        verify(items, times(clients)).available(42L);
        assertEquals(new MarketCache.Reads(31, 0, 1, 0, 0), cache.snapshot().detail());
    }

    @Test void emptyValueIsAHitAndCommitMakesItemVisible() {
        when(items.selectById(71L)).thenReturn(null, item("80"));
        when(items.available(42L)).thenReturn(true);
        assertNull(cache.detail(71));
        assertNull(cache.detail(71));
        commit(cache);
        assertNotNull(cache.detail(71));
        assertEquals(new MarketCache.Reads(0, 1, 2, 0, 0), cache.snapshot().detail());
    }

    @Test void databaseFailureReleasesClaimAndDoesNotReplayQuery() {
        var failure = new IllegalStateException("database offline");
        when(items.selectById(71L)).thenThrow(failure).thenReturn(item("80"));
        when(items.available(42L)).thenReturn(true);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> cache.detail(71)));
        verify(items).selectById(71L);
        assertNotNull(cache.detail(71));
        assertNotNull(cache.detail(71));
        assertEquals(new MarketCache.Reads(1, 0, 2, 0, 0), cache.snapshot().detail());
    }

    @Test void staleHotFillIsCountedSeparatelyFromErrors() throws Exception {
        var pause = new Pause();
        when(items.selectList(any())).thenAnswer(call -> pause.hold(List.of()));
        pause.overlap(cache::hot, () -> commit(cache));
        assertEquals(new MarketCache.Reads(0, 0, 1, 1, 0), cache.snapshot().hot());
    }

    @Test void cachedItemStillRequiresAnEnabledSeller() {
        when(items.selectById(71L)).thenReturn(item("80"));
        when(items.available(42L)).thenReturn(true, false);
        assertNotNull(cache.detail(71));
        assertNull(cache.detail(71));
        verify(items).selectById(71L);
        verify(items, times(2)).available(42L);
    }

    @Test void oldReaderCannotAbandonANewerClaim() {
        var local = new MarketStore.Local();
        assertNull(local.claimOrRead("k", "a"));
        local.invalidate(List.of("k"));
        assertNull(local.claimOrRead("k", "b"));
        assertFalse(local.finish("k", "a", null, 0));
        assertEquals("b", local.claimOrRead("k", "c"));
        assertTrue(local.finish("k", "b", "[]", 60));
        assertFalse(local.finish("k", "a", "null", 20));
        assertEquals("[]", local.read("k"));
    }

    @Test void unavailableRedisFallsBackAndFailedInvalidationIsRetried() {
        var redis = mock(StringRedisTemplate.class);
        var failure = new RedisConnectionFailureException("test offline");
        when(redis.opsForValue()).thenThrow(failure);
        var keys = List.of("ct:v1:item:71", "ct:v1:hot");
        when(redis.delete(keys)).thenThrow(failure, failure).thenReturn(2L);
        var remote = new MarketCache(items, redis, new ObjectMapper(), true);
        when(items.selectById(71L)).thenReturn(item("80"));
        when(items.available(42L)).thenReturn(true);

        assertEquals(new BigDecimal("80"), remote.detail(71).price);
        verify(items).selectById(71L);
        assertEquals(new MarketCache.Reads(0, 0, 1, 0, 1), remote.snapshot().detail());
        commit(remote);
        assertEquals(1, remote.snapshot().evictionFailures());
        remote.retryEviction();
        assertEquals(1, remote.snapshot().pendingEvictions());
        remote.retryEviction();
        assertEquals(0, remote.snapshot().pendingEvictions());
        assertEquals(1, remote.snapshot().recoveredEvictions());
        verify(redis, times(3)).delete(keys);
    }
}
