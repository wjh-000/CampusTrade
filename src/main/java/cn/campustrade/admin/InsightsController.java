package cn.campustrade.admin;

import cn.campustrade.common.Api;
import cn.campustrade.mapper.InsightsMapper;
import cn.campustrade.mapper.InsightsMapper.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

@RestController
@Tag(name="运营看板")
public class InsightsController {
    private final InsightsMapper mapper;

    public InsightsController(InsightsMapper mapper) {
        this.mapper = mapper;
    }

    public record Day(String date, long registrations, long orders, BigDecimal amount) {}
    public record Dashboard(List<Day> days, List<CategoryCount> categories) {}

    @Operation(summary="管理员查看北京时间近七日注册与交易趋势、当前在售商品分类",
               description="按完成日计算折后成交额，含线下面交，不减后续退款，不代表实际入账。")
    @GetMapping("/api/admin/insights")
    @Transactional(readOnly=true)
    public Api<Dashboard> dashboard() {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        LocalDate first = LocalDate.now(zone).minusDays(6);
        long start = first.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = first.plusDays(7).atStartOfDay(zone).toInstant().toEpochMilli();
        var counts = new long[7];
        var sales = new Sales[7];
        for (Growth g : mapper.growth(start, end)) counts[g.dayIndex()] = g.registrations();
        for (Sales s : mapper.sales(start, end)) sales[s.dayIndex()] = s;
        var days = new ArrayList<Day>();
        for (int i=0; i<7; i++) {
            Sales day = sales[i] == null ? new Sales(i, 0, BigDecimal.ZERO) : sales[i];
            days.add(new Day(first.plusDays(i).toString(), counts[i], day.orders(), day.amount()));
        }
        return Api.ok(new Dashboard(days, mapper.categories()));
    }
}
