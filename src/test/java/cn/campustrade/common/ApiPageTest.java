package cn.campustrade.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ApiPageTest {
    @ParameterizedTest
    @CsvSource({"1, 8, 0", "3, 6, 12", "10000, 50, 12"})
    void emptyPageOnlyCountsOnce(int page, int size, long total) {
        var calls = new ArrayList<String>();
        var result = Api.<String>page(page, size, () -> {
            calls.add("count");
            return total;
        }, limit -> fail("空页不应查询列表 " + limit));

        assertEquals(List.of("count"), calls);
        assertEquals(new Api.Page<>(List.of(), total, page, size), result);
    }

    @Test
    void oneRemainingItemStillRequiresAListQuery() {
        // 总数比偏移量只多一条，必须保留最后一件商品。
        var calls = new ArrayList<String>();
        var result = Api.page(3, 6, () -> {
            calls.add("count");
            return 13L;
        }, limit -> {
            calls.add(limit);
            return List.of("耳机");
        });

        assertEquals(List.of("count", "LIMIT 6 OFFSET 12"), calls);
        assertEquals(new Api.Page<>(List.of("耳机"), 13, 3, 6), result);
    }

    @ParameterizedTest
    @CsvSource({"0, 8", "10001, 8", "1, 0", "1, 51"})
    void invalidParametersNeverQuery(int page, int size) {
        var error = assertThrows(Problem.class, () -> Api.page(page, size,
                () -> fail("非法参数不应统计总数"), limit -> fail("非法参数不应查询列表")));
        assertEquals(400, error.status);
        assertEquals("INVALID", error.code);
    }
}
