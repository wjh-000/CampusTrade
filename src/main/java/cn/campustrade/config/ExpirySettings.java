package cn.campustrade.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** 限制每次扫描读取的订单数，避免一次加载过多编号。接单期限和扫描间隔仍由 OrderTiming 管理。 */
@Validated
@ConfigurationProperties(prefix = "trade.expiry")
public record ExpirySettings(
        @Min(value = 1, message = "超时订单批量不能小于 1")
        @Max(value = 1000, message = "超时订单批量不能超过 1000")
        int batchSize) {}
