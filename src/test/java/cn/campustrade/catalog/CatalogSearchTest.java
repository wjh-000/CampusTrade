package cn.campustrade.catalog;

import cn.campustrade.catalog.CatalogService.Sort;
import cn.campustrade.common.Problem;
import cn.campustrade.mapper.ItemMapper;
import cn.campustrade.model.Item;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogSearchTest {
    private final ItemMapper items = mock(ItemMapper.class);
    private final CatalogService catalog = new CatalogService(items, null, null, null, null, null, null, null);

    @ParameterizedTest(name = "关键词长度 {0}，最低价 {1}，最高价 {2}")
    @CsvSource({
        "65, , ",
        "1, -0.01, ",
        "1, , -0.01",
        "1, 19.91, 19.90"
    })
    void invalidSearchNeverCallsItemMapper(int length, BigDecimal min, BigDecimal max) {
        // 空列表示未填价格。用合法分页参数，确保本次失败来自搜索条件。
        var error = assertThrows(Problem.class, () -> catalog.search(
                "书".repeat(length), null, null, min, max, Sort.NEWEST, 1, 8, null, false));

        assertEquals(400, error.status);
        assertEquals("INVALID", error.code);
        verifyNoInteractions(items);
    }

    @Test
    void validBoundaryWithNoMatchesOnlyCounts() {
        // 关键词刚好达到上限，两个金额数值相等。合法空结果仍需先查总数。
        when(items.selectCount(any())).thenReturn(0L);

        var page = catalog.search("书".repeat(64), null, null, new BigDecimal("19.90"),
                new BigDecimal("19.9"), Sort.NEWEST, 1, 8, null, false);

        assertEquals(0, page.total());
        assertTrue(page.rows().isEmpty());
        verify(items).selectCount(any());
        verifyNoMoreInteractions(items);
    }

    @ParameterizedTest
    @CsvSource({
        "NEWEST, 'id DESC'",
        "LOW, 'price ASC,id DESC'",
        "HIGH, 'price DESC,id DESC'",
        "HOT, 'sales DESC,id DESC'"
    })
    void addsOrderingToTheSameFilterOnlyAfterCounting(Sort sort, String order) {
        var filters = new ArrayList<Wrapper<Item>>();
        when(items.selectCount(any())).thenAnswer(call -> {
            Wrapper<Item> filter = call.getArgument(0);
            // 条件对象后面会变化，须在统计发生时检查生成的 SQL。
            String sql = filter.getSqlSegment();
            assertTrue(sql.contains("LOWER(title)"));
            assertFalse(sql.contains("ORDER BY") || sql.contains("LIMIT"));
            filters.add(filter);
            return 12L;
        });

        var page = catalog.search("耳机", null, null, null, null, sort, 2, 6, null, false);

        assertEquals(12, page.total());
        assertEquals(1, filters.size());
        var filter = filters.get(0);
        verify(items).selectList(same(filter));
        String sql = filter.getSqlSegment().replace(", ", ",");
        assertTrue(sql.contains("LOWER(title)"));
        assertTrue(sql.endsWith("ORDER BY " + order + " LIMIT 6 OFFSET 6"), sql);
    }

    @Test
    void emptyPageKeepsItsOwnUnsortedFilter() {
        var filters = new ArrayList<Wrapper<Item>>();
        when(items.selectCount(any())).thenAnswer(call -> {
            filters.add(call.getArgument(0));
            return 6L;
        });

        var empty = catalog.search("", null, null, null, null, Sort.HOT, 2, 6, 42L, false);
        catalog.search("", null, null, null, null, Sort.NEWEST, 1, 6, null, true);

        assertEquals(6, empty.total());
        assertTrue(empty.rows().isEmpty());
        assertNotSame(filters.get(0), filters.get(1));
        String ownerSql = filters.get(0).getSqlSegment();
        assertTrue(ownerSql.contains("seller_id"));
        assertFalse(ownerSql.contains("ORDER BY") || ownerSql.contains("LIMIT"));
        assertFalse(filters.get(1).getSqlSegment().contains("seller_id"));
        verify(items, times(1)).selectList(any());
        verify(items).selectList(same(filters.get(1)));
    }
}
