package cn.campustrade.order;

import cn.campustrade.config.ExpirySettings;
import cn.campustrade.mapper.TradeOrderMapper;
import cn.campustrade.model.TradeOrder;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExpiryJobTest {
    private final TradeOrderMapper orders = mock(TradeOrderMapper.class);
    private final OrderService service = mock(OrderService.class);
    private final ExpiryJob job = new ExpiryJob(orders, service, new ExpirySettings(2));

    @Test void passesOnlyIdsInQueryOrderWithOneCutoff() {
        // 故意让大编号排在前面，检查不会截断为 int 或按编号重新排序。
        var ids = List.of(3_000_000_000L, 7L);
        when(orders.<Long>selectObjs(any())).thenReturn(ids);

        job.sweep();

        ArgumentCaptor<QueryWrapper<TradeOrder>> captured = ArgumentCaptor.captor();
        verify(orders).selectObjs(captured.capture());
        verifyNoMoreInteractions(orders);
        var query = captured.getValue();
        assertEquals("id", query.getSqlSelect());
        String sql = query.getSqlSegment();
        assertTrue(sql.contains("status =") && sql.contains("expires_at <="), sql);
        assertTrue(sql.endsWith("ORDER BY expires_at ASC LIMIT 2"), sql);
        assertTrue(query.getParamNameValuePairs().containsValue("PENDING"));

        var id = ArgumentCaptor.forClass(Long.class);
        var cutoff = ArgumentCaptor.forClass(Long.class);
        verify(service, times(2)).expire(id.capture(), cutoff.capture());
        assertEquals(ids, id.getAllValues());
        // 同一轮选单与逐笔复查应使用同一个时间点。
        assertEquals(cutoff.getValue(), cutoff.getAllValues().get(0));
        assertTrue(query.getParamNameValuePairs().containsValue(cutoff.getValue()));
    }

    @Test void emptyIdListSkipsExpiry() {
        when(orders.<Long>selectObjs(any())).thenReturn(List.of());
        job.sweep();
        verify(orders).selectObjs(any());
        verifyNoInteractions(service);
    }
}
