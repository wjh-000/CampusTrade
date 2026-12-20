package cn.campustrade.order;

import cn.campustrade.config.OrderTiming;
import cn.campustrade.mapper.TradeOrderMapper;
import cn.campustrade.model.TradeOrder;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrderListTest {
    private final TradeOrderMapper orders = mock(TradeOrderMapper.class);
    private final OrderService service = new OrderService(null, orders, null, null, null,
            new OrderTiming(30, 30000), null, null, mock(GraduationService.class), null, null, null, null);

    @ParameterizedTest(name = "用户 {0}，查看卖单 {1}")
    @CsvSource({"42, false, buyer_id", "42, true, seller_id", ", false, "})
    void reusesFilterAfterCounting(Long user, boolean selling, String column) {
        var counted = new ArrayList<Wrapper<TradeOrder>>();
        when(orders.selectCount(any())).thenAnswer(call -> {
            Wrapper<TradeOrder> filter = call.getArgument(0);
            // 查询条件会原地变化，必须在计数发生时检查，不能等列表查完再回看。
            String sql = filter.getSqlSegment();
            assertFalse(sql.contains("ORDER BY") || sql.contains("LIMIT"), sql);
            assertEquals("buyer_id".equals(column), sql.contains("buyer_id"), sql);
            assertEquals("seller_id".equals(column), sql.contains("seller_id"), sql);
            counted.add(filter);
            return 3L;
        });
        var last = new TradeOrder();
        when(orders.selectList(any())).thenReturn(List.of(last));

        var result = service.list(user, selling, 2, 2);

        assertEquals(3, result.total());
        assertEquals(List.of(last), result.rows());
        assertEquals(1, counted.size());
        var filter = counted.get(0);
        verify(orders).selectList(same(filter));
        String sql = filter.getSqlSegment();
        if (column != null) assertTrue(sql.contains(column), sql);
        assertTrue(sql.endsWith("ORDER BY id DESC LIMIT 2 OFFSET 2"), sql);
    }

    @Test
    void emptyBuyerPageNeverSharesConditionsWithNextSellerQuery() {
        var filters = new ArrayList<Wrapper<TradeOrder>>();
        when(orders.selectCount(any())).thenAnswer(call -> {
            filters.add(call.getArgument(0));
            return 2L;
        });

        var empty = service.list(42L, false, 2, 2);
        service.list(73L, true, 1, 2);

        assertEquals(2, empty.total());
        assertTrue(empty.rows().isEmpty());
        assertEquals(2, filters.size());
        assertNotSame(filters.get(0), filters.get(1));
        String first = filters.get(0).getSqlSegment();
        assertTrue(first.contains("buyer_id"));
        assertFalse(first.contains("ORDER BY") || first.contains("LIMIT"));
        assertFalse(filters.get(1).getSqlSegment().contains("buyer_id"));
        verify(orders, times(1)).selectList(any());
    }
}
