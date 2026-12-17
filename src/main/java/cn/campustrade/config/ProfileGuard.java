package cn.campustrade.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({OrderTiming.class, ExpirySettings.class})
public class ProfileGuard {

    // 读取合并后的配置，在创建数据源和执行 schema.sql 前拦截错误组合。
    @Bean
    static BeanFactoryPostProcessor checkTradeProfile(Environment env) {
        return factory -> {
            boolean local = env.matchesProfiles("local");
            boolean mysql = env.matchesProfiles("mysql");
            if (local == mysql) {
                throw new IllegalStateException("请在 local 和 mysql 中选择一个运行环境，不能同时启用");
            }
            if (env.getRequiredProperty("trade.seed", Boolean.class)) {
                String url = env.getProperty("spring.datasource.url", "");
                String poolUrl = env.getProperty("spring.datasource.hikari.jdbc-url", url);
                if (!local || !url.startsWith("jdbc:h2:") || !poolUrl.startsWith("jdbc:h2:")) {
                    throw new IllegalStateException("只有 local 环境使用 H2 时才能开启演示数据，请检查 trade.seed 和数据库地址");
                }
            }
        };
    }
}
