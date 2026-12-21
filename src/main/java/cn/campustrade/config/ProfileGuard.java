package cn.campustrade.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({OrderTiming.class, ExpirySettings.class})
public class ProfileGuard {

    // 注册门槛与演示账号、模拟钱包分别控制。公网版忽略旧部署中遗留的注册码。
    public static boolean requiresInvite(Environment env) {
        return env.matchesProfiles("prod", "preview");
    }

    // 读取合并后的配置，在创建数据源和执行 Flyway 迁移 前拦截错误组合。
    @Bean
    static BeanFactoryPostProcessor checkTradeProfile(Environment env) {
        return factory -> {
            boolean local = env.matchesProfiles("local");
            boolean mysql = env.matchesProfiles("mysql");
            boolean railway = env.matchesProfiles("railway");
            if (railway ? local || mysql : local == mysql) {
                throw new IllegalStateException("请在 local、mysql 和 railway 中选择一个运行环境，不能同时启用");
            }
            boolean preview = env.matchesProfiles("preview");
            boolean prod = env.matchesProfiles("prod");
            if (preview || prod || railway) {
                String url = env.getRequiredProperty("spring.datasource.url");
                String pool = env.getProperty("spring.datasource.hikari.jdbc-url", url);
                // 免费版只能写入专用卷。平台未挂卷时不能静默改用临时文件。
                if (railway && (!"/data".equals(env.getProperty("RAILWAY_VOLUME_MOUNT_PATH"))
                        || !url.startsWith("jdbc:h2:file:/data/campustrade/campus;") || !pool.equals(url)
                        || env.getRequiredProperty("trade.redis", Boolean.class))) {
                    throw new IllegalStateException("railway 需要挂载 /data 持久卷并使用独立文件库");
                }
                if (preview && (!local || !url.startsWith("jdbc:h2:mem:") || !pool.equals(url)
                        || !"127.0.0.1".equals(env.getProperty("server.address")))) {
                    throw new IllegalStateException("preview 仅限本机内存演练");
                }
                if (prod && (!mysql || !url.startsWith("jdbc:mysql:") || !pool.startsWith("jdbc:mysql:"))) {
                    throw new IllegalStateException("prod 仅支持 MySQL");
                }
                if (env.getRequiredProperty("trade.seed", Boolean.class)) {
                    throw new IllegalStateException("试用模式须关闭演示数据");
                }
                if (requiresInvite(env) && !env.getProperty("REGISTRATION_CODE", "").matches("[A-Za-z0-9_-]{16,64}")) {
                    throw new IllegalStateException("封闭试用须配置 16 至 64 位随机注册邀请码");
                }
                if (env.getProperty("springdoc.api-docs.enabled", Boolean.class, true)
                        || env.getProperty("springdoc.swagger-ui.enabled", Boolean.class, true)) {
                    throw new IllegalStateException("试用环境必须关闭接口文档");
                }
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
