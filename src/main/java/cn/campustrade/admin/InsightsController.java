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

    public record Day(String date, long registrations, long orders, BigDecimal amount, BigDecimal refunds, long refundCount) {}
    public record Dashboard(List<Day> days, List<CategoryCount> categories) {}

    @Operation(summary="管理员查看北京时间指定时段（默认七天，最多九十天）注册与交易趋势、当前在售商品分类",
               description="按完成日计算折后成交额，含线下面交，不减后续退款，不代表实际入账。")
    @GetMapping("/api/admin/insights")
    @Transactional(readOnly=true)
    public Api<Dashboard> dashboard(@RequestParam(required=false) LocalDate from,
                                   @RequestParam(required=false) LocalDate to) {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        LocalDate last = to==null ? LocalDate.now(zone) : to;
        LocalDate first = from==null ? last.minusDays(6) : from;
        long length = java.time.temporal.ChronoUnit.DAYS.between(first,last)+1;
        if (length<1 || length>90 || first.getYear()<1970 || last.getYear()>2100)
            throw cn.campustrade.common.Problem.bad("选择 1970 至 2100 年内连续 1 到 90 天");
        int n = (int) length;
        long start = first.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = first.plusDays(n).atStartOfDay(zone).toInstant().toEpochMilli();
        var counts = new long[n];
        var sales = new Sales[n];
        var refunds = new Sales[n];
        for (Sales r : mapper.refunds(start,end)) refunds[r.dayIndex()] = r;
        for (Growth g : mapper.growth(start, end)) counts[g.dayIndex()] = g.registrations();
        for (Sales s : mapper.sales(start, end)) sales[s.dayIndex()] = s;
        var days = new ArrayList<Day>();
        for (int i=0; i<n; i++) {
            Sales day = sales[i] == null ? new Sales(i, 0, BigDecimal.ZERO) : sales[i];
            days.add(new Day(first.plusDays(i).toString(), counts[i], day.orders(), day.amount(),
                    refunds[i]==null ? BigDecimal.ZERO : refunds[i].amount(),refunds[i]==null ? 0 : refunds[i].orders()));
        }
        return Api.ok(new Dashboard(days, mapper.categories()));
    }
}
