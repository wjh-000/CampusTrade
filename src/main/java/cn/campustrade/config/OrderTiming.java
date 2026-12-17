package cn.campustrade.config;

import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/** 接单期限以分钟计，超时扫描间隔以毫秒计。只有前者参与计算订单截止时间。 */
@Validated
@ConfigurationProperties(prefix = "trade")
public record OrderTiming(
        @Positive(message = "接单期限必须为正整数（分钟）") int expireMinutes,
        @Positive(message = "扫描间隔必须为正整数（毫秒）") long scanMs) {
    public long ttlMillis() {
        return Duration.ofMinutes(expireMinutes).toMillis();
    }
}
