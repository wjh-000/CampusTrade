package cn.campustrade.wallet;

import cn.campustrade.mapper.WalletMapper;
import org.slf4j.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class SettlementJob {
    private static final Logger log = LoggerFactory.getLogger(SettlementJob.class);
    private final WalletMapper wallets;
    private final WalletService service;

    public SettlementJob(WalletMapper wallets, WalletService service) {
        this.wallets = wallets;
        this.service = service;
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    public void run() {
        long now = System.currentTimeMillis();
        for (long id : wallets.due(now)) {
            try {
                service.releaseDue(id, now);
            } catch (RuntimeException e) {
                log.error("自动结算失败，下一轮重试 orderId={}", id, e);
            }
        }
    }
}
