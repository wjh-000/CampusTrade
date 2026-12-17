package cn.campustrade.order;

import cn.campustrade.common.Problem;
import cn.campustrade.config.ExpirySettings;
import cn.campustrade.mapper.TradeOrderMapper;
import cn.campustrade.model.TradeOrder;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.slf4j.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class ExpiryJob {
    private static final Logger log = LoggerFactory.getLogger(ExpiryJob.class);
    private final TradeOrderMapper orders;
    private final OrderService service;
    private final int batchSize;

    public ExpiryJob(TradeOrderMapper orders, OrderService service, ExpirySettings settings) {
        this.orders = orders;
        this.service = service;
        this.batchSize = settings.batchSize();
    }

    @Scheduled(fixedDelayString="${trade.scan-ms}", initialDelayString="${trade.scan-ms}")
    public void sweep() {
        long now = System.currentTimeMillis();
        // selectObjs 只映射第一列。这里只取 BIGINT 编号，关单时仍会逐笔复查最新状态。
        List<Long> ids = orders.selectObjs(new QueryWrapper<TradeOrder>().select("id")
                .eq("status", "PENDING").le("expires_at", now).orderByAsc("expires_at")
                // 只追加启动时验证过的整数，不能直接拼接外部输入。
                .last("LIMIT " + batchSize));
        for (long id : ids) {
            try {
                service.expire(id, now);
            } catch (Problem e) {
                log.info("过期订单 {} 状态冲突 {}", id, e.code);
            } catch (RuntimeException e) {
                log.error("关单失败，下次重试 id={}", id, e);
            }
        }
    }
}
