package cn.campustrade;

import cn.campustrade.catalog.*;
import cn.campustrade.common.Problem;
import cn.campustrade.config.OrderTiming;
import cn.campustrade.mapper.*;
import cn.campustrade.model.*;
import cn.campustrade.order.*;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static cn.campustrade.catalog.CatalogService.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ct;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.profiles.active=local", "trade.expire-minutes=7", "trade.scan-ms=600000",
        "trade.expiry.batch-size=2", "logging.level.root=WARN"})
@AutoConfigureMockMvc
class CampusIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountMapper users;
    @Autowired CatalogService catalog;
    @Autowired ItemMapper items;
    @Autowired OrderService service;
    @Autowired TradeOrderMapper orders;
    @Autowired NoticeMapper notices;
    @Autowired MarketCache cache;
    @Autowired ExpiryJob job;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    long buyer, seller;
    Item item;

    @Test void expiryJobUsesConfiguredDelay(@Autowired ScheduledTaskHolder holder, @Autowired OrderTiming timing) {
        // Spring 会包装实际执行对象。按任务描述定位扫描方法，无需等待十分钟或访问框架私有字段。
        String method = ExpiryJob.class.getName() + ".sweep";
        var tasks = holder.getScheduledTasks().stream().map(entry -> entry.getTask())
                .filter(task -> method.equals(task.toString()))
                .toList();
        assertEquals(1, tasks.size(), "未找到唯一的扫描任务 " + method);
        var task = assertInstanceOf(FixedDelayTask.class, tasks.get(0));
        assertEquals(600_000L, timing.scanMs());
        assertEquals(timing.scanMs(), task.getInitialDelayDuration().toMillis());
        assertEquals(timing.scanMs(), task.getIntervalDuration().toMillis());
    }

    @Test void publicExpiryMatchesNewOrder() throws Exception {
        var response = mvc.perform(get("/api/config")).andExpect(status().isOk()).andReturn().getResponse();
        JsonNode config = json.readTree(response.getContentAsByteArray()).path("data");
        // 接口只公开演示开关、期限与试用标记，不把服务器的其他配置输出给访客。
        assertEquals(json.readTree("{\"demo\":true,\"expireMinutes\":7,\"pilot\":false,\"inviteRequired\":false}"), config);
        var order = service.place(buyer, request());
        assertEquals(7 * 60_000L, order.expiresAt - order.createdAt);
    }

    @Test
    void readinessFollowsStartupState(@Autowired ApplicationContext context,
                                     @Autowired ApplicationAvailability availability) throws Exception {
        var initial = availability.getReadinessState();
        assertEquals(ReadinessState.ACCEPTING_TRAFFIC, initial);
        try {
            AvailabilityChangeEvent.publish(context, ReadinessState.REFUSING_TRAFFIC);
            mvc.perform(get("/healthz")).andExpect(status().isServiceUnavailable());
            mvc.perform(get("/readyz")).andExpect(status().isServiceUnavailable())
                    .andExpect(content().string(""));
        } finally {
            // 多个测试共享 Spring 容器，断言失败也要恢复就绪状态。
            AvailabilityChangeEvent.publish(context, initial);
        }
        mvc.perform(get("/healthz")).andExpect(status().isOk());
        mvc.perform(get("/readyz")).andExpect(status().isNoContent())
                .andExpect(content().string(""));
    }

    private long user(String name) {
        return users.selectOne(new QueryWrapper<Account>().eq("username", name)).id;
    }

    @BeforeEach
    void init() {
        buyer = user("buyer");
        seller = user("seller");
        item = catalog.save(seller, null, form(1, null));
    }

    private Form form(int stock, Integer version) {
        return new Form("测试相机", "带镜头", Category.DIGITAL, Quality.GOOD, "东门",
                "0", new BigDecimal("19.90"), stock, version, null);
    }

    private OrderService.Checkout request() {
        return new OrderService.Checkout(item.id, 1, item.price, UUID.randomUUID().toString());
    }

    private String token(String login) throws Exception {
        var result = mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("username", login, "password", "Campus@123"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.user.passwordHash").doesNotExist())
                .andReturn().getResponse();
        return "Bearer " + json.readTree(result.getContentAsByteArray()).at("/data/token").asText();
    }

    private JsonNode searchOperation() throws Exception {
        var spec = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(spec.getContentAsByteArray()).path("paths").path("/api/items").path("get");
    }

    @Test void exactPriceDocumentationMatchesSearch() throws Exception {
        JsonNode operation = searchOperation();
        assertTrue(operation.path("security").isArray() && operation.path("security").isEmpty());
        var request = get("/api/items");
        var names = new HashSet<String>();
        for (JsonNode param : operation.path("parameters")) {
            String name = param.path("name").asText();
            if (!Set.of("min", "max").contains(name)) continue;
            assertTrue(names.add(name));
            assertEquals("query", param.path("in").asText());
            assertFalse(param.path("required").asBoolean(true));
            JsonNode schema = param.path("schema");
            assertEquals("number", schema.path("type").asText());
            assertTrue(schema.path("minimum").isNumber());
            assertEquals(0, schema.path("minimum").decimalValue().signum());
            assertFalse(schema.has("exclusiveMinimum"));
            assertFalse(schema.has("default"));
            assertTrue(param.path("example").isNumber());
            assertEquals(0, new BigDecimal("268").compareTo(param.path("example").decimalValue()));
            // 直接用文档提供的示例发请求，避免测试与文档各维护一份输入。
            request.param(name, param.path("example").asText());
        }
        assertEquals(Set.of("min", "max"), names);
        JsonNode success = media(operation.path("responses"), 200);
        assertEquals("#/components/schemas/ApiPageItem", success.at("/schema/$ref").asText());
        var response = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse();
        JsonNode actual = json.readTree(response.getContentAsByteArray());
        JsonNode example = success.path("example");
        assertEquals(1, actual.at("/data/rows").size());
        assertEquals(1, example.at("/data/rows").size());
        // 示例中的编号和发布时间仅用于展示，真实值由演示库初始化时生成。
        for (String path : List.of("/code", "/message", "/data/total", "/data/page",
                "/data/size", "/data/rows/0/title", "/data/rows/0/price")) {
            assertEquals(actual.at(path), example.at(path), path);
        }
    }

    @ParameterizedTest
    @CsvSource({"min=-0.01,NEGATIVE_MIN", "max=-0.01,NEGATIVE_MAX", "min=300&max=200,REVERSED_RANGE"})
    void priceErrorExamplesMatchSearch(String query, String name) throws Exception {
        JsonNode example = namedExample(searchOperation().path("responses"), 400, name);
        var response = mvc.perform(get("/api/items?" + query))
                .andExpect(status().isBadRequest()).andReturn().getResponse();
        assertEquals(json.readTree(response.getContentAsByteArray()), example);
    }

    @ParameterizedTest(name = "取消订单文档与接口一致，管理入口={0}")
    @ValueSource(booleans = {false, true})
    void cancelExamplesMatchApi(boolean adminRoute) throws Exception {
        String path = adminRoute ? "/api/admin/orders/{id}/cancel" : "/api/orders/{id}/{action}";
        var spec = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
        JsonNode document = json.readTree(spec.getContentAsByteArray());
        JsonNode operation = document.path("paths").path(path).path("post");
        assertFalse(operation.has("requestBody"));
        assertTrue(operation.path("summary").asText().contains("取消"));
        JsonNode responses = operation.path("responses");
        String ref = responses.path("200").path("content").path("application/json").path("schema").path("$ref").asText();
        assertEquals("#/components/schemas/ApiTradeOrder", ref);
        assertEquals("#/components/schemas/TradeOrder",
                document.at(ref.substring(1)).at("/properties/data/$ref").asText());

        // 管理入口只支持取消，不应出现卖家接单的选项。
        if (adminRoute) {
            assertFalse(media(responses, 400).has("examples"));
            String description = responses.at("/400/description").asText();
            assertTrue(description.contains("订单编号") && description.contains("cancel"), description);
            assertFalse(description.contains("操作名") || description.contains("action"), description);
            assertFalse(media(responses, 409).has("examples"));
            assertFalse(media(responses, 200).has("examples"));
        }
        var order = service.place(buyer, request());
        String template = path.replace("{action}", "CANCEL");
        String url = template.replace("{id}", order.id.toString());
        String buyerToken = token("buyer");
        String adminToken = token("admin");
        String authorized = adminRoute ? adminToken : buyerToken;
        // 管理员不是这笔订单的交易方，在普通入口也不能代替双方操作。
        String forbidden = adminRoute ? buyerToken : adminToken;
        // 普通入口有两种 400 示例，由 orderBadRequestExamplesMatchApi 分别核对。
        if (adminRoute) assertExample(responses, 400, template.replace("{id}", "bad-id"), authorized);
        assertExample(responses, 401, url, null);
        assertExample(responses, 403, url, forbidden);
        assertExample(responses, 404, template.replace("{id}", "-1"), authorized);
        if (adminRoute) {
            mvc.perform(post(url).header("Authorization", authorized))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CANCELLED"));
            assertExample(responses, 409, url, authorized);
        } else {
            assertOrderSuccess(responses, "CANCEL", "CANCELLED", url, authorized);
            assertNamedConflict(responses, "CANCEL", url, authorized);
        }
    }

    @ParameterizedTest(name = "订单 400 示例 {2} 对应 {0}/{1}")
    @CsvSource({"bad-id, CANCEL, id", "27, accept, action", "27, ' ', action", "bad-id, accept, id"})
    void orderBadRequestExamplesMatchApi(String id, String action, String field) throws Exception {
        JsonNode responses = orderActionOperation().path("responses");
        JsonNode examples = media(responses, 400).path("examples");
        assertEquals(2, examples.size(), "普通入口的 400 应分别说明 id 和 action");
        assertTrue(examples.at("/id/summary").asText().contains("订单编号"));
        assertTrue(examples.at("/action/summary").asText().contains("操作名"));
        assertTrue(responses.at("/400/description").asText().contains("先检查 id"));

        // 两项都错时，先绑定的 id 决定响应。按 JSON 对象比较，不能只比同为 400 的状态码。
        var result = mvc.perform(post("/api/orders/{id}/{action}", id, action)
                        .header("Authorization", token("seller")))
                .andExpect(status().isBadRequest()).andReturn().getResponse();
        assertEquals(json.readTree(result.getContentAsByteArray()), namedExample(responses, 400, field));
    }

    @ParameterizedTest(name = "不支持的订单操作 [{0}] 应给出大写选项")
    @ValueSource(strings = {"accept", "Complete", "cancel", "ACCEPTED", "unknown-42", " "})
    void invalidOrderActionExplainsChoicesWithoutChanges(String action) throws Exception {
        var order = service.place(buyer, request());
        mvc.perform(post("/api/orders/{id}/{action}", order.id, action)
                        .header("Authorization", token("seller")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID"))
                .andExpect(jsonPath("$.message").value("订单操作（action）请使用大写 ACCEPT（接单）、COMPLETE（确认收货）或 CANCEL（取消订单）"))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));

        // 操作名有误时不应接单、释放预留库存或新增通知。
        assertEquals("PENDING", orders.selectById(order.id).status);
        assertEquals(0, items.selectById(item.id).stock);
        assertEquals(2L, notices.selectCount(new QueryWrapper<Notice>().eq("order_id", order.id)));
    }

    @Test void actionHintRespectsLoginAndIdErrors() throws Exception {
        mvc.perform(post("/api/orders/1/accept"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        // 编号先绑定，两处都填错时应沿用编号的通用格式提示。
        mvc.perform(post("/api/orders/bad-id/accept").header("Authorization", token("seller")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID"))
                .andExpect(jsonPath("$.message").value("请检查字段名称、格式和参数范围"));
    }

    @Test void acceptExamplesMatchApi() throws Exception {
        JsonNode responses = orderActionOperation().path("responses");
        var order = service.place(buyer, request());
        String path = "/api/orders/" + order.id + "/";
        String sellerToken = token("seller");
        String buyerToken = token("buyer");
        assertExample(responses, 403, path + "ACCEPT", buyerToken);
        assertNamedConflict(responses, "COMPLETE", path + "COMPLETE", buyerToken);
        assertOrderSuccess(responses, "ACCEPT", "ACCEPTED", path + "ACCEPT", sellerToken);
        assertNamedConflict(responses, "ACCEPT", path + "ACCEPT", sellerToken);
        assertOrderSuccess(responses, "COMPLETE", "COMPLETED", path + "COMPLETE", buyerToken);
    }

    @Test void completeExamplesCoverPermissionAndRetry() throws Exception {
        JsonNode operation = orderActionOperation();
        JsonNode responses = operation.path("responses");
        var order = service.place(buyer, request());
        service.change(order.id, seller, false, OrderPolicy.Action.ACCEPT);
        String url = "/api/orders/" + order.id + "/COMPLETE";
        String buyerToken = token("buyer");
        String sellerToken = token("seller");

        // 同一笔订单完成前后，卖家都无权确认。买家再次确认才是状态冲突。
        assertExample(responses, 403, url, sellerToken);
        assertOrderSuccess(responses, "COMPLETE", "COMPLETED", url, buyerToken);
        assertExample(responses, 403, url, sellerToken);
        assertNamedConflict(responses, "COMPLETE", url, buyerToken);
        assertEquals("COMPLETED", orders.selectById(order.id).status);

        // 错误 JSON 沿用原示例，还要检查生成的说明能否区分这两种情况。
        String description = operation.path("description").asText();
        String forbidden = responses.at("/403/description").asText();
        String conflict = media(responses, 409).at("/examples/COMPLETE/summary").asText();
        assertAll(
                () -> assertTrue(description.contains("非买家返回 403"), description),
                () -> assertTrue(description.contains("重复确认返回 409"), description),
                () -> assertTrue(forbidden.contains("非买家确认收货"), forbidden),
                () -> assertTrue(conflict.contains("尚未接单") && conflict.contains("重复确认"), conflict));
    }

    @Transactional // 回滚这笔已到期的待接单订单，避免占用其他测试的扫描名额。
    @Test void expiredAcceptMatchesDocumentedConflict() throws Exception {
        var order = service.place(buyer, request());
        // 只改当前测试订单的截止时间，模拟定时任务还没扫描到的待接单订单。
        assertEquals(1, jdbc.update("UPDATE trade_order SET expires_at=0 WHERE id=?", order.id));
        assertNamedConflict(orderActionOperation().path("responses"), "ACCEPT",
                "/api/orders/" + order.id + "/ACCEPT", token("seller"));
        assertEquals("PENDING", orders.selectById(order.id).status);
    }

    private JsonNode orderActionOperation() throws Exception {
        var spec = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(spec.getContentAsByteArray()).path("paths")
                .path("/api/orders/{id}/{action}").path("post");
    }

    private JsonNode media(JsonNode responses, int status) {
        return responses.path(String.valueOf(status)).path("content").path("application/json");
    }

    private JsonNode namedExample(JsonNode responses, int status, String name) {
        JsonNode content = media(responses, status);
        assertFalse(content.has("example"), "同一媒体类型不能同时声明 example 和 examples");
        JsonNode example = content.path("examples").path(name).path("value");
        assertTrue(example.isObject(), "缺少 JSON 示例 " + status + " " + name);
        return example;
    }

    private void assertNamedConflict(JsonNode responses, String action, String url, String auth) throws Exception {
        var result = mvc.perform(post(url).header("Authorization", auth))
                .andExpect(status().isConflict()).andReturn().getResponse();
        assertEquals(json.readTree(result.getContentAsByteArray()), namedExample(responses, 409, action));
    }

    private void assertOrderSuccess(JsonNode responses, String action, String state, String url, String auth)
            throws Exception {
        var result = mvc.perform(post(url).header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value(state))
                .andReturn().getResponse();
        JsonNode actual = json.readTree(result.getContentAsByteArray());
        JsonNode example = namedExample(responses, 200, action);
        // 编号与时间由服务器生成，只比较字段集合和由测试商品、动作决定的值。
        assertEquals(actual.path("code"), example.path("code"));
        assertEquals(actual.path("message"), example.path("message"));
        JsonNode data = actual.path("data");
        JsonNode sample = example.path("data");
        assertEquals(data.size(), sample.size());
        data.fieldNames().forEachRemaining(key -> assertTrue(sample.hasNonNull(key), key));
        for (String key : List.of("status", "title", "quantity", "cover", "location", "unitPrice", "total")) {
            assertEquals(data.path(key), sample.path(key), key);
        }
    }

    private void assertExample(JsonNode responses, int expectedStatus, String url, String auth) throws Exception {
        var request = post(url);
        if (auth != null) request.header("Authorization", auth);
        var response = mvc.perform(request).andExpect(status().is(expectedStatus)).andReturn().getResponse();
        JsonNode example = media(responses, expectedStatus).path("example");
        assertEquals(json.readTree(response.getContentAsByteArray()), example, "文档示例不一致 " + expectedStatus);
    }

    @ParameterizedTest
    @CsvSource({"username,xy,账号", "nickname,'　',昵称", "campus,' ',学校或校区", "password,short,密码"})
    void registrationGivesActionableHints(String field, String value, String hint) throws Exception {
        var body = new HashMap<>(Map.of("username", "hint_user", "password", "Campus@123",
                "nickname", "测试同学", "campus", "东校区"));
        body.put(field, value);
        mvc.perform(post("/api/auth/register").contentType("application/json").content(json.writeValueAsBytes(body)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString(hint)));
        assertEquals(0L, users.selectCount(new QueryWrapper<Account>().eq("username", "hint_user")));
    }

    @Test @Transactional
    void utf8PasswordBoundaryIsConsistentAcrossRegistrationAndLogin() throws Exception {
        var body = new HashMap<>(Map.of("username", "byte_limit", "password", "字".repeat(24),
                "nickname", "同学", "campus", "校园"));
        for (String action : List.of("register", "login")) {
            if (action.equals("login")) {
                body.remove("nickname");
                body.remove("campus");
            }
            String path = "/api/auth/" + action;
            body.put("password", "字".repeat(24) + "a");
            mvc.perform(post(path).contentType("application/json").content(json.writeValueAsBytes(body)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("密码 UTF-8 长度不能超过 72 字节"));
            body.put("password", "字".repeat(24));
            mvc.perform(post(path).contentType("application/json").content(json.writeValueAsBytes(body)))
                    .andExpect(status().isOk());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/items", "/api/items/discover"})
    void bothSearchRoutesExplainInvalidPriceRange(String path) throws Exception {
        mvc.perform(get(path).param("q", "相机").param("min", "20").param("max", "19.99"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("最低价不能高于最高价，请调整其中一项"));
    }

    @Test void endpointsRequireAuthenticationAndRole() throws Exception {
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/users").header("Authorization", token("buyer"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/users").header("Authorization", token("admin"))).andExpect(status().isOk());
        mvc.perform(post("/api/auth/register").contentType("application/json").content("""
                {"username":"fake","password":"12345678","nickname":"test","campus":"A","roleName":"ADMIN"}
                """)).andExpect(status().isBadRequest());
    }

    @Test void revokedTokenStaysInvalidAfterReenable() throws Exception {
        String admin = token("admin");
        String old = token("buyer");
        for (boolean enabled : new boolean[]{false, true}) {
            mvc.perform(patch("/api/admin/users/" + buyer + "?enabled=" + enabled).header("Authorization", admin))
                    .andExpect(status().isOk());
            mvc.perform(get("/api/me").header("Authorization", old)).andExpect(status().isUnauthorized());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "1.0", "2147483648", "0", "10001"})
    void invalidPageIdentifiesTheField(String value) throws Exception {
        assertPaginationError("page", value, "页码（page）请填写 1 到 10000 之间的整数");
    }

    @ParameterizedTest
    @ValueSource(strings = {"xyz", "1.9", "2147483648", "0", "51"})
    void invalidSizeIdentifiesTheField(String value) throws Exception {
        assertPaginationError("size", value, "每页条数（size）请填写 1 到 50 之间的整数");
    }

    private void assertPaginationError(String field, String value, String hint) throws Exception {
        mvc.perform(get("/api/items").param(field, value))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID"))
                .andExpect(jsonPath("$.message").value(hint))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"buyer", "2", " ", "private-direction-42"})
    void invalidSellingExplainsBothOrderViews(String value) throws Exception {
        mvc.perform(get("/api/orders").header("Authorization", token("buyer")).param("selling", value))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID"))
                .andExpect(jsonPath("$.message").value("订单方向（selling）请填写 false（我买到的）或 true（我卖出的）"))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));
    }

    @ParameterizedTest
    @CsvSource({", false", "'', false", "false, false", "true, true"})
    void sellingKeepsDefaultAndExplicitViews(String value, boolean selling) throws Exception {
        // 同一账号先买后卖，核对实际订单编号，避免两个空列表掩盖方向错误。
        var bought = service.place(buyer, request());
        var other = catalog.save(buyer, null, form(1, null));
        var sold = service.place(seller, new OrderService.Checkout(
                other.id, 1, other.price, UUID.randomUUID().toString()));
        var query = get("/api/orders").header("Authorization", token("buyer")).param("size", "1");
        if (value != null) query.param("selling", value);
        mvc.perform(query).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].id").value(selling ? sold.id : bought.id));
    }

    @Test void sellingHintDoesNotReplaceOtherParameterErrors() throws Exception {
        String auth = token("seller");
        mvc.perform(patch("/api/items/{id}", item.id).header("Authorization", auth).param("active", "buyer"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("请检查字段名称、格式和参数范围"));
        mvc.perform(get("/api/orders").header("Authorization", auth).param("selling", "true").param("page", "x"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("页码（page）请填写 1 到 10000 之间的整数"));
    }

    @Test void paginationHintsKeepDefaultsAndOtherErrors() throws Exception {
        mvc.perform(get("/api/items").param("page", "").param("size", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(8));
        mvc.perform(get("/api/items").param("sort", "unknown"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("请检查字段名称、格式和参数范围"));
    }

    @ParameterizedTest
    @CsvSource({"page=private-page,page", "size=private-size,size", "page=998817,page", "size=776639,size",
            "page=0&size=51,page", "page=0&size=private-size,size"})
    void logsOnlyTheRejectedPaginationField(String query, String field) throws Exception {
        assertRejectionLog(query, "invalidField=" + field);
    }

    @ParameterizedTest
    @CsvSource({
            "min=-89123.45,NEGATIVE_MIN",
            "max=-78654.32,NEGATIVE_MAX",
            "min=89123.45&max=78654.32,REVERSED_RANGE",
            "min=-89123.45&max=-78654.32,NEGATIVE_MIN",
            "min=89123.45&max=-78654.32,NEGATIVE_MAX"
    })
    void logsOnlyTheRejectedSearchPriceRule(String query, String reason) throws Exception {
        assertRejectionLog(query, "priceError=" + reason);
    }

    @ParameterizedTest
    @ValueSource(strings = {"private-action", " "})
    void logsOnlyRejectedOrderActionWithTemplate(String value) throws Exception {
        String auth = token("seller");
        withAccessLog(entries -> {
            var response = mvc.perform(post("/api/orders/{id}/{action}", 9876543210L, value)
                            .header("Authorization", auth).param("invalidField", "page"))
                    .andExpect(status().isBadRequest()).andReturn().getResponse();
            assertEquals(1, entries.size());
            var event = entries.get(0);
            String id = response.getHeader("X-Request-Id");
            assertNotNull(id);
            assertEquals(id, event.getMDCPropertyMap().get("requestId"));
            String line = event.getFormattedMessage();
            assertTrue(line.contains(" method=POST path=/api/orders/{id}/{action} status=400 "), line);
            assertEquals(" invalidField=action", line.replaceFirst("^.* thresholdMs=\\d+", ""));
            assertFalse(line.contains("private-") || line.contains("9876543210")
                    || line.contains("%20") || line.contains(auth));
        });
    }

    @Test void actionLogDoesNotMislabelOtherRequests() throws Exception {
        var order = service.place(buyer, request());
        String sellerAuth = token("seller");
        String buyerAuth = token("buyer");
        String path = "/api/orders/" + order.id + "/ACCEPT";
        withAccessLog(entries -> {
            // 登录或编号检查先失败时也隐藏原路径，但没有证据说错误来自操作名。
            mvc.perform(post("/api/orders/123/private-anonymous")).andExpect(status().isUnauthorized());
            mvc.perform(post("/api/orders/private-id/private-action").header("Authorization", sellerAuth))
                    .andExpect(status().isBadRequest());
            mvc.perform(post(path).header("Authorization", buyerAuth)).andExpect(status().isForbidden());
            mvc.perform(post(path + "?invalidField=action").header("Authorization", sellerAuth))
                    .andExpect(status().isOk());
            mvc.perform(post(path).header("Authorization", sellerAuth)).andExpect(status().isConflict());

            var statuses = List.of(401, 400, 403, 200, 409);
            assertEquals(statuses.size(), entries.size());
            for (int i = 0; i < entries.size(); i++) {
                String line = entries.get(i).getFormattedMessage();
                String expectedPath = i < 2 ? "/api/orders/{id}/{action}" : path;
                assertTrue(line.contains(" path=" + expectedPath + " status=" + statuses.get(i) + " "), line);
                assertFalse(line.contains("private-") || line.contains("invalidField="));
            }
        });
    }

    @Test void logsOnlyRejectedSellingWithRequestId() throws Exception {
        String auth = token("seller");
        withAccessLog(entries -> {
            var response = mvc.perform(get("/api/orders?selling=private-direction&invalidField=page")
                            .header("Authorization", auth))
                    .andExpect(status().isBadRequest()).andReturn().getResponse();
            // 连续请求覆盖分页错误、其他布尔参数、客户端自带标记及未登录拦截。
            mvc.perform(get("/api/orders?selling=true&page=private-page").header("Authorization", auth))
                    .andExpect(status().isBadRequest());
            mvc.perform(patch("/api/items/{id}?active=private-active", item.id).header("Authorization", auth))
                    .andExpect(status().isBadRequest());
            mvc.perform(get("/api/orders?selling=false&invalidField=selling").header("Authorization", auth))
                    .andExpect(status().isOk());
            mvc.perform(get("/api/orders?selling=private-anonymous")).andExpect(status().isUnauthorized());

            assertEquals(5, entries.size());
            String id = response.getHeader("X-Request-Id");
            assertNotNull(id);
            assertEquals(id, entries.get(0).getMDCPropertyMap().get("requestId"));
            var expected = List.of(" invalidField=selling", " invalidField=page", "", "", "");
            for (int i = 0; i < entries.size(); i++) {
                String line = entries.get(i).getFormattedMessage();
                assertEquals(expected.get(i), line.replaceFirst("^.* thresholdMs=\\d+", ""));
                assertFalse(line.contains("private-") || line.contains("?") || line.contains(auth));
            }
        });
    }

    private void assertRejectionLog(String query, String marker) throws Exception {
        withAccessLog(entries -> {
            mvc.perform(get("/api/items?" + query + "&q=private-query&priceError=private-marker"))
                    .andExpect(status().isBadRequest());
            // 同一线程连续处理其他错误和正常请求，标记不能残留，也不能由客户端指定。
            mvc.perform(get("/api/items?sort=private-sort")).andExpect(status().isBadRequest());
            mvc.perform(get("/api/items?min=private-price")).andExpect(status().isBadRequest());
            mvc.perform(get("/api/items?priceError=REVERSED_RANGE")).andExpect(status().isOk());
            var lines = entries.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertEquals(4, lines.size());
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                assertEquals(i == 0 ? " " + marker : "", line.replaceFirst("^.* thresholdMs=\\d+", ""));
                assertFalse(line.contains("private-") || line.contains("998817") || line.contains("776639"));
                assertFalse(line.contains("89123.45") || line.contains("78654.32"));
            }
        });
    }

    @FunctionalInterface
    private interface AccessLogCheck {
        void check(List<ILoggingEvent> entries) throws Exception;
    }

    private void withAccessLog(AccessLogCheck check) throws Exception {
        var logger = (Logger) LoggerFactory.getLogger("cn.campustrade.common.TraceFilter");
        var oldLevel = logger.getLevel();
        var captured = new ListAppender<ILoggingEvent>() {
            @Override protected void append(ILoggingEvent entry) {
                // 在请求结束、MDC 清除编号前保存日志现场。
                entry.prepareForDeferredProcessing();
                super.append(entry);
            }
        };
        captured.start();
        logger.setLevel(Level.INFO);
        logger.addAppender(captured);
        try {
            check.check(captured.list);
        } finally {
            logger.detachAppender(captured);
            logger.setLevel(oldLevel);
            captured.stop();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "min=50&max=1,最低价不能高于最高价，请调整其中一项",
            "min=19.91&max=19.90,最低价不能高于最高价，请调整其中一项",
            "min=-0.01,最低价不能小于 0",
            "max=-0.01,最高价不能小于 0",
            "min=-1&max=-2,最低价不能小于 0",
            "min=0&max=-1,最高价不能小于 0",
            "min=abc,请检查字段名称、格式和参数范围"
    })
    void searchPriceErrorsExplainTheFirstProblem(String query, String hint) throws Exception {
        mvc.perform(get("/api/items?" + query))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID"))
                .andExpect(jsonPath("$.message").value(hint))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test void searchKeywordLengthHasItsOwnHint() throws Exception {
        mvc.perform(get("/api/items").param("q", "书".repeat(64)))
                .andExpect(status().isOk());
        // 多项规则同时失败时，先提示关键词，不能误导用户只调整价格。
        mvc.perform(get("/api/items").param("q", "书".repeat(65)).param("min", "50").param("max", "1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID"))
                .andExpect(jsonPath("$.message").value("搜索关键词长度不能超过 64，请缩短后重试"))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test void equalSearchPricesIncludeTheExactPrice() throws Exception {
        // 本用例刚发布的商品定价 19.90 元，两端写法不同，金额相同。
        mvc.perform(get("/api/items?min=19.90&max=19.9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].id").value(item.id))
                .andExpect(jsonPath("$.data.rows[0].price").value(19.9));
    }

    @Test void badInputsAndUnknownImages() throws Exception {
        mvc.perform(get("/api/items?size=100")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/items?q=%25")).andExpect(status().isOk());
        var fake = new MockMultipartFile("file", "x.png", "image/png", "not a photo".getBytes());
        mvc.perform(multipart("/api/photos").file(fake).header("Authorization", token("seller")))
                .andExpect(status().isBadRequest());
    }

    @Test void uploadAndReadImage() throws Exception {
        var bytes = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2, 2, 1), "png", bytes);
        var file = new MockMultipartFile("file", "small.png", "image/png", bytes.toByteArray());
        var body = mvc.perform(multipart("/api/photos").file(file).header("Authorization", token("seller")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        mvc.perform(get("/api/photos/" + json.readTree(body).get("data").asText()))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png"));
    }

    @Test void staleEditAndBlockedRelistingAreRejected() {
        assertThrows(Problem.class, () -> catalog.save(buyer, item.id, form(2, 0)));
        assertEquals(1, cache.detail(item.id).stock);
        service.place(buyer, request());
        assertEquals(0, cache.detail(item.id).stock);
        assertThrows(Problem.class, () -> catalog.save(seller, item.id, form(2, 0)));
        catalog.status(user("admin"), item.id, true, false);
        assertNull(cache.detail(item.id));
        assertThrows(Problem.class, () -> catalog.status(seller, item.id, false, true));
    }

    @Test void cannotBuyOwnItemOrChangePrice() {
        assertThrows(Problem.class, () -> service.place(seller, request()));
        assertThrows(Problem.class, () -> service.place(buyer,
                new OrderService.Checkout(item.id, 1, BigDecimal.ONE, "test-price")));
        assertEquals(1, items.selectById(item.id).stock);
    }

    @Test void rejectNonIntegralOrOutOfRangeQuantityBeforeReservation() throws Exception {
        String auth = token("buyer");
        for (String quantity : List.of("1.9", "1.0", "0", "100", "null", "\"一件\"")) {
            String body = """
                    {"itemId":%d,"quantity":%s,"expectedPrice":19.90,"requestId":"strict-quantity-%d"}
                    """.formatted(item.id, quantity, item.id);
            mvc.perform(post("/api/orders").header("Authorization", auth)
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID"))
                    .andExpect(jsonPath("$.message").value("购买数量请填写 1 到 99 之间的整数"));
        }
        assertEquals(1, items.selectById(item.id).stock);
        assertEquals(0, orders.selectCount(new QueryWrapper<TradeOrder>().eq("item_id", item.id)));
    }

    @Test void duplicateAndDifferentPayload() {
        var first = request();
        var placed = service.place(buyer, first);
        assertEquals(placed.id, service.place(buyer, first).id);
        assertThrows(Problem.class, () -> service.place(buyer,
                new OrderService.Checkout(item.id, 2, item.price, first.requestId())));
        assertEquals(2, notices.selectCount(new QueryWrapper<Notice>().eq("order_id", placed.id)));
    }

    @Test void expiryBatchLeavesRemainingOrdersForNextSweep() {
        item = catalog.save(seller, null, form(4, null));
        var third = service.place(buyer, request());
        var first = service.place(buyer, request());
        var second = service.place(buyer, request());
        var future = service.place(buyer, request());
        // 让最先创建的订单最后到期，验证按截止时间取前两笔，保留第四笔原期限。
        assertEquals(1, jdbc.update("UPDATE trade_order SET expires_at=3 WHERE id=?", third.id));
        assertEquals(1, jdbc.update("UPDATE trade_order SET expires_at=1 WHERE id=?", first.id));
        assertEquals(1, jdbc.update("UPDATE trade_order SET expires_at=2 WHERE id=?", second.id));
        assertEquals(0, items.selectById(item.id).stock);

        job.sweep();
        assertEquals("EXPIRED", orders.selectById(first.id).status);
        assertEquals("EXPIRED", orders.selectById(second.id).status);
        assertEquals("PENDING", orders.selectById(third.id).status);
        assertEquals(2, items.selectById(item.id).stock);

        job.sweep();
        assertEquals("EXPIRED", orders.selectById(third.id).status);
        assertEquals(3, items.selectById(item.id).stock);
        job.sweep();
        assertEquals(3, items.selectById(item.id).stock);
        assertEquals("PENDING", orders.selectById(future.id).status);
        assertEquals(future.expiresAt, orders.selectById(future.id).expiresAt);
    }

    @Test void timeoutRestoresOnceAndKeepsOfflineState() {
        var order = service.place(buyer, request());
        catalog.status(seller, item.id, false, false);
        jdbc.update("UPDATE trade_order SET expires_at=0 WHERE id=?", order.id);
        job.sweep();
        job.sweep();
        assertEquals("EXPIRED", orders.selectById(order.id).status);
        assertEquals(1, items.selectById(item.id).stock);
        assertNull(cache.detail(item.id));
    }

    @Test void rollbackRestoresStockOrderAndNotices() {
        long before = notices.selectCount(null);
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            service.place(buyer, request());
            assertEquals(0, items.selectById(item.id).stock);
            throw new IllegalStateException("模拟事务末尾故障");
        }));
        assertEquals(1, items.selectById(item.id).stock);
        assertEquals(0, orders.selectCount(new QueryWrapper<TradeOrder>().eq("item_id", item.id)));
        assertEquals(before, notices.selectCount(null));
    }

    @Test void twoDifferentBuyersCompeteForLastItem() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        var buyers = List.of(buyer, user("admin"));
        try {
            var results = new ArrayList<Future<Boolean>>();
            for (long id : buyers) results.add(pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                try {
                    service.place(id, request());
                    return true;
                } catch (Problem ex) {
                    assertEquals(409, ex.status);
                    return false;
                }
            }));
            assertNotEquals(results.get(0).get(10, TimeUnit.SECONDS), results.get(1).get(10, TimeUnit.SECONDS));
            assertEquals(0, items.selectById(item.id).stock);
            assertEquals(1, orders.selectCount(new QueryWrapper<TradeOrder>().eq("item_id", item.id)));
        } finally {
            pool.shutdownNow();
        }
    }
}
