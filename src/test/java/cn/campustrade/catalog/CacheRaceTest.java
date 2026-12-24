package cn.campustrade.catalog;

import cn.campustrade.mapper.ItemMapper;
import cn.campustrade.model.Item;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CacheRaceTest {
    final ItemMapper items = mock(ItemMapper.class);
    final MarketCache cache = new MarketCache(items, null, new ObjectMapper(), false);

    static Item item(String price) {
        var item = new Item();
        item.id = 71L;
        item.sellerId = 42L;
        item.status = "ACTIVE";
        item.price = new BigDecimal(price);
        return item;
    }

    // 手动触发与 Spring 提交相同的回调，使读、提交、旧结果返回三步的顺序可控。
    static void commit(MarketCache writer) {
        TransactionSynchronizationManager.initSynchronization();
        try {
            writer.evictOnCommit(71);
            TransactionSynchronizationManager.getSynchronizations().forEach(callback -> callback.afterCommit());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    static class Pause {
        final CountDownLatch selected = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);

        <T> T hold(T snapshot) throws InterruptedException {
            selected.countDown();
            assertTrue(resume.await(10, TimeUnit.SECONDS), "等待卖家提交超时");
            return snapshot;
        }

        void overlap(Supplier<?> read, Runnable write) throws Exception {
            var thread = Executors.newSingleThreadExecutor();
            try {
                var old = thread.submit(read::get);
                assertTrue(selected.await(10, TimeUnit.SECONDS), "旧读没有到达预期位置");
                write.run();
                resume.countDown();
                old.get(10, TimeUnit.SECONDS);
            } finally {
                resume.countDown();
                thread.shutdownNow();
            }
        }
    }

    @Test void slowDetailMustNotRestoreOldPriceAfterCommit() throws Exception {
        var pause = new Pause();
        when(items.available(42L)).thenReturn(true);
        when(items.selectById(71L)).thenAnswer(call -> pause.hold(item("100"))).thenReturn(item("80"));
        pause.overlap(() -> cache.detail(71), () -> commit(cache));
        assertEquals(new BigDecimal("80"), cache.detail(71).price);
        verify(items, times(2)).selectById(71L);
    }

    @Test void slowHotListMustNotRestoreDelistedItem() throws Exception {
        var pause = new Pause();
        when(items.activeSellers(anyList())).thenReturn(Set.of(42L));
        when(items.selectList(any())).thenAnswer(call -> pause.hold(List.of(item("100")))).thenReturn(List.of());
        pause.overlap(cache::hot, () -> commit(cache));
        assertTrue(cache.hot().isEmpty(), "已下架商品重新出现在热榜");
    }

    @Test void slowNullMustNotHideRelistedItem() throws Exception {
        var pause = new Pause();
        when(items.available(42L)).thenReturn(true);
        when(items.selectById(71L)).thenAnswer(call -> pause.hold(null)).thenReturn(item("80"));
        pause.overlap(() -> cache.detail(71), () -> commit(cache));
        assertNotNull(cache.detail(71), "旧空结果覆盖了重新上架的商品");
    }
}
