package cn.campustrade;

import cn.campustrade.config.ExpirySettings;
import cn.campustrade.config.OrderTiming;
import cn.campustrade.config.ProfileGuard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class ProfileIsolationTest {

    // 用真实的 YAML 和指定参数做配置测试，不继承开发机的部署变量，也不创建数据库连接。
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> {
                var sources = context.getEnvironment().getPropertySources();
                sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                new ConfigDataApplicationContextInitializer().initialize(context);
            })
            .withUserConfiguration(ProfileGuard.class);

    @Test
    void pilotRequiresMysqlCodeAndPrivateDocs() {
        var pilot = runner.withPropertyValues("spring.profiles.active=mysql,prod");
        pilot.run(ctx -> assertThat(ctx).hasFailed());
        pilot.withPropertyValues("REGISTRATION_CODE=short").run(ctx -> assertThat(ctx).hasFailed());
        String code = "REGISTRATION_CODE=test-only-registration";
        runner.withPropertyValues("spring.profiles.active=local,prod", code)
                .run(ctx -> assertThat(ctx).hasFailed());
        pilot.withPropertyValues(code, "springdoc.api-docs.enabled=true")
                .run(ctx -> assertThat(ctx).hasFailed());
        pilot.withPropertyValues(code).run(ctx -> assertThat(ctx).hasNotFailed());
        var preview = runner.withPropertyValues("spring.profiles.active=local,preview", code);
        preview.run(ctx -> assertThat(ctx).hasNotFailed());
        preview.withPropertyValues("server.address=0.0.0.0").run(ctx -> assertThat(ctx).hasFailed());
        preview.withPropertyValues("spring.datasource.url=jdbc:h2:file:./data/campus")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void railwayRequiresDedicatedVolumeAndDoesNotInheritLocalDemo() {
        var free = runner.withPropertyValues("spring.profiles.active=railway");
        free.run(ctx -> assertThat(ctx).hasFailed());
        var mounted = free.withPropertyValues("RAILWAY_VOLUME_MOUNT_PATH=/data");
        mounted.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            var env = ctx.getEnvironment();
            assertThat(env.getProperty("trade.seed", Boolean.class)).isFalse();
            assertThat(env.getProperty("trade.redis", Boolean.class)).isFalse();
            assertThat(env.getProperty("spring.datasource.url")).startsWith("jdbc:h2:file:/data/");
        });
        // 升级前已配置邀请码的服务与全新服务都应公开注册。
        mounted.withPropertyValues("REGISTRATION_CODE=old").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ProfileGuard.requiresInvite(ctx.getEnvironment())).isFalse();
        });
        for (String override : new String[]{"spring.datasource.url=jdbc:h2:mem:temp", "trade.seed=true",
                "trade.redis=true", "springdoc.swagger-ui.enabled=true", "spring.profiles.active=local,railway"}) {
            mounted.withPropertyValues(override).run(ctx -> assertThat(ctx).hasFailed());
        }
    }

    @Test
    void defaultProfileKeepsLocalDemo() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            var env = context.getEnvironment();
            assertThat(env.matchesProfiles("local")).isTrue();
            assertThat(env.getProperty("spring.datasource.url")).startsWith("jdbc:h2:file:");
            assertThat(env.getProperty("trade.seed", Boolean.class)).isTrue();
            assertThat(env.getProperty("trade.redis", Boolean.class)).isFalse();
        });
    }

    @Test
    void mysqlDoesNotInheritDemoSettings() {
        runner.withPropertyValues("spring.profiles.active=mysql").run(context -> {
            assertThat(context).hasNotFailed();
            var env = context.getEnvironment();
            assertThat(env.getProperty("spring.datasource.url")).startsWith("jdbc:mysql:");
            assertThat(env.getProperty("trade.seed", Boolean.class)).isFalse();
            assertThat(env.getProperty("trade.redis", Boolean.class)).isTrue();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "mysql"})
    void expiryOverrideStaysInOneContext(String profile) {
        var selected = runner.withPropertyValues("spring.profiles.active=" + profile);
        selected.withPropertyValues("TRADE_EXPIRE_MINUTES=1").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(OrderTiming.class).ttlMillis()).isEqualTo(60_000L);
        });
        // 再建一个没有覆盖值的上下文，确认默认值没有被上一次演示改写。
        selected.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(OrderTiming.class).ttlMillis()).isEqualTo(1_800_000L);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void nonPositiveExpiryFailsAtStartup(String value) {
        runner.withPropertyValues("trade.expire-minutes=" + value).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("接单期限必须为正整数");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.5", "abc", "2147483648"})
    void invalidExpiryFormatFailsAtStartup(String value) {
        runner.withPropertyValues("TRADE_EXPIRE_MINUTES=" + value).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("trade.expire-minutes");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "mysql"})
    void scanIntervalKeepsTheOrderDeadlineIndependent(String profile) {
        var selected = runner.withPropertyValues("spring.profiles.active=" + profile);
        selected.withPropertyValues("TRADE_SCAN_MS=5000").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getEnvironment().getProperty("trade.scan-ms", Long.class)).isEqualTo(5_000L);
            assertThat(context.getBean(OrderTiming.class).ttlMillis()).isEqualTo(1_800_000L);
        });
        // 只改接单期限时，扫描间隔仍应使用默认的 30 秒。
        selected.withPropertyValues("TRADE_EXPIRE_MINUTES=1").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getEnvironment().getProperty("trade.scan-ms", Long.class)).isEqualTo(30_000L);
            assertThat(context.getBean(OrderTiming.class).ttlMillis()).isEqualTo(60_000L);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void nonPositiveScanIntervalFailsAtStartup(String value) {
        runner.withPropertyValues("TRADE_SCAN_MS=" + value).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("扫描间隔必须为正整数");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1.5", "abc", "9223372036854775808"})
    void invalidScanIntervalFormatFailsAtStartup(String value) {
        runner.withPropertyValues("TRADE_SCAN_MS=" + value).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("trade.scan-ms");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "mysql"})
    void expiryBatchIsIndependentOfTiming(String profile) {
        var selected = runner.withPropertyValues("spring.profiles.active=" + profile);
        for (int size : new int[]{1, 1000}) {
            selected.withPropertyValues("TRADE_EXPIRY_BATCH_SIZE=" + size).run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBean(ExpirySettings.class).batchSize()).isEqualTo(size);
                assertThat(context.getBean(OrderTiming.class)).isEqualTo(new OrderTiming(30, 30_000L));
            });
        }
        selected.withPropertyValues("TRADE_EXPIRE_MINUTES=1", "TRADE_SCAN_MS=5000").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(ExpirySettings.class).batchSize()).isEqualTo(100);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1001"})
    void expiryBatchRejectsOutOfRangeValues(String value) {
        runner.withPropertyValues("TRADE_EXPIRY_BATCH_SIZE=" + value).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("超时订单批量不能");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1.5", "abc", "2147483648"})
    void expiryBatchRejectsInvalidIntegers(String value) {
        runner.withPropertyValues("TRADE_EXPIRY_BATCH_SIZE=" + value).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("trade.expiry.batch-size");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"myslq", "local,mysql", "mysql,local"})
    void requireOneDatabaseProfile(String profiles) {
        runner.withPropertyValues("spring.profiles.active=" + profiles).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("选择一个运行环境");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"spring.profiles.active=mysql", "spring.datasource.url=jdbc:mysql://db/test",
            "spring.datasource.hikari.jdbc-url=jdbc:mysql://db/test"})
    void rejectDemoOverrides(String override) {
        runner.withPropertyValues(override, "trade.seed=true").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("才能开启演示数据");
        });
    }
}
