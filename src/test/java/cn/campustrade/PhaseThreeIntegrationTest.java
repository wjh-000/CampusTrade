package cn.campustrade;

import cn.campustrade.catalog.CatalogService;
import cn.campustrade.mapper.*;
import cn.campustrade.model.*;
import cn.campustrade.order.OrderService;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static cn.campustrade.catalog.CatalogService.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:phase_three;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.profiles.active=local", "trade.scan-ms=600000", "logging.level.root=WARN"})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PhaseThreeIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CatalogService catalog;
    @Autowired OrderService orders;
    @Autowired JdbcTemplate jdbc;
    @Autowired ItemMapper items;

    @Autowired cn.campustrade.auth.AccountService accounts;
    String buyer, seller, admin, other;
    long buyerId, sellerId;
    Item item;

    private JsonNode request(String auth, MockHttpServletRequestBuilder req, int expected) throws Exception {
        if (auth != null) req.header("Authorization", auth);
        var res = mvc.perform(req).andExpect(status().is(expected)).andReturn().getResponse();
        return json.readTree(res.getContentAsByteArray()).path("data");
    }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder req, Object data) throws Exception {
        return req.contentType("application/json").content(json.writeValueAsBytes(data));
    }

    private JsonNode login(String name) throws Exception {
        return request(null, body(post("/api/auth/login"), Map.of("username", name, "password", "Campus@123")), 200);
    }


    @BeforeAll void commonUsers() throws Exception {
        admin = "Bearer " + login("admin").path("token").asText();
        other = "Bearer " + login("buyer").path("token").asText();
    }

    private JsonNode createUser() throws Exception {
        String name = "u" + UUID.randomUUID().toString().substring(0, 8);
        accounts.create(name, "Campus@123", name, "东校区", "USER");
        return login(name);
    }

    @BeforeEach void publish() throws Exception {
        var b = createUser();
        var s = createUser();
        buyerId = b.at("/user/id").asLong();
        sellerId = s.at("/user/id").asLong();
        buyer = "Bearer " + b.path("token").asText();
        seller = "Bearer " + s.path("token").asText();
        item = catalog.save(sellerId, null, new Form("台灯", "磨砂", Category.LIFE, Quality.GOOD,
                "书店", "0", new BigDecimal("29.90"), 2, null, null));
    }

    private void fund(String amount, int expected) throws Exception {
        request(buyer, body(post("/api/wallet/top-ups"),
                Map.of("amount", new BigDecimal(amount), "requestId", "deposit_01")), expected);
    }

    private List<Integer> race(Callable<Integer> a, Callable<Integer> b) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var gate = new CyclicBarrier(2);
        try {
            var x = pool.submit(() -> { gate.await(5, TimeUnit.SECONDS); return a.call(); });
            var y = pool.submit(() -> { gate.await(5, TimeUnit.SECONDS); return b.call(); });
            var results = new ArrayList<>(List.of(x.get(10, TimeUnit.SECONDS), y.get(10, TimeUnit.SECONDS)));
            Collections.sort(results);
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private int statusOf(String auth, MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.header("Authorization", auth)).andReturn().getResponse().getStatus();
    }

    private Map<String,Object> rule(String type, int quota, int threshold) {
        return new HashMap<>(Map.of("kind", type, "itemId", item.id, "discount", 5, "minSpend", threshold,
                "quota", quota, "startsAt", 0, "endsAt", System.currentTimeMillis() + 600_000));
    }

    private long offer(String type, int quota, int threshold) throws Exception {
        return request(seller, body(post("/api/promotions"), rule(type, quota, threshold)), 200).get("id").asLong();
    }

    private MockHttpServletRequestBuilder buy(long promo, int qty, String code) throws Exception {
        return body(post("/api/orders"), Map.of("itemId", item.id, "quantity", qty,
                "expectedPrice", item.price, "requestId", code, "promotionId", promo));
    }

    private int remaining(long id) {
        return jdbc.queryForObject("SELECT remaining FROM promotion WHERE id=?", Integer.class, id);
    }

    @Test void historyIsPrivateAndChangesPicks() throws Exception {
        String path = "/api/me/history";
        request(null, get(path), 401);
        request(buyer, put(path + "/" + item.id), 200);
        request(buyer, put(path + "/" + item.id), 200);
        assertEquals(1, request(buyer, get(path), 200).size());
        assertEquals(0, request(seller, get(path), 200).size());
        var picks = request(buyer, get("/api/me/recommendations"), 200);
        assertEquals("LIFE", picks.get(0).get("category").asText());
        assertNotEquals(item.id.longValue(), picks.get(0).get("id").asLong());
        assertEquals(1, request(buyer, delete(path), 200).asInt());
        assertTrue(request(buyer, get(path), 200).isEmpty());
        for (var row : request(seller, get("/api/me/recommendations"), 200))
            assertNotEquals(sellerId, row.get("sellerId").asLong());
    }

    @Test void onlySellerAndValidRules() throws Exception {
        request(buyer, body(post("/api/promotions"), rule("COUPON", 1, 0)), 403);
        request(seller, body(post("/api/promotions"), rule("FLASH", 3, 0)), 400);
        request(seller, body(post("/api/promotions"), rule("FLASH", 1, 2)), 400);
        var future = rule("FLASH", 1, 0);
        future.put("startsAt", System.currentTimeMillis() + 300_000);
        var id = request(seller, body(post("/api/promotions"), future), 200).get("id").asLong();
        request(buyer, buy(id, 1, "too_soon"), 409);
        request(buyer, put("/api/promotions/" + id + "/claim"), 400);
        assertEquals(2, items.selectById(item.id).stock);
        assertEquals(1, remaining(id));
    }

    @Test void claimRaceAndHolderIsolation() throws Exception {
        long id = offer("COUPON", 1, 0);
        String path = "/api/promotions/" + id + "/claim";
        request(seller, put(path), 400);
        assertEquals(List.of(200,409), race(() -> statusOf(buyer, put(path)), () -> statusOf(other, put(path))));
        assertEquals(0, remaining(id));
        String list = "/api/promotions?mine=true&itemId=" + item.id;
        boolean won = request(buyer, get(list), 200).get("total").asInt() == 1;
        request(won ? buyer : other, put(path), 200);
        request(won ? other : buyer, buy(id, 1, "not_mine"), 409);
        assertEquals(2, items.selectById(item.id).stock);
    }

    @Test void oneRedemptionAndRestoreOnlyToOriginalBuyer() throws Exception {
        long id = offer("COUPON", 1, 20);
        request(buyer, put("/api/promotions/" + id + "/claim"), 200);
        var order = request(buyer, buy(id, 1, "coupon_1"), 200);
        long oid = order.get("id").asLong();
        assertEquals(24.90, order.get("total").asDouble(), .001);
        assertEquals(oid, request(buyer, buy(id, 1, "coupon_1"), 200).get("id").asLong());
        request(buyer, buy(id, 1, "coupon_2"), 409);
        request(buyer, body(post("/api/orders"), Map.of("itemId", item.id, "quantity", 1,
                "expectedPrice", item.price, "requestId", "coupon_1")), 409);
        assertEquals(1, items.selectById(item.id).stock);
        orders.expire(oid, order.get("expiresAt").asLong());
        assertEquals(0, remaining(id));
        request(buyer, buy(id, 1, "coupon_2"), 200);
        assertEquals(1, items.selectById(item.id).stock);
    }

    @Test void thresholdAndDeadlineRollback() throws Exception {
        long id = offer("COUPON", 1, 40);
        request(buyer, put("/api/promotions/" + id + "/claim"), 200);
        request(buyer, buy(id, 1, "too_small"), 409);
        jdbc.update("UPDATE promotion SET ends_at=1 WHERE id=?", id);
        request(buyer, buy(id, 2, "too_late"), 409);
        assertEquals(2, items.selectById(item.id).stock);
    }

    @Test void oneFlashPlaceForTwoBuyersAndOneRestock() throws Exception {
        long id = offer("FLASH", 1, 0);
        request(buyer, buy(id, 2, "two_units"), 400);
        assertEquals(List.of(200,409), race(() -> statusOf(buyer, buy(id,1,"one_unit")),
                () -> statusOf(other, buy(id,1,"one_unit"))));
        assertEquals(0, remaining(id));
        assertEquals(1, items.selectById(item.id).stock);
        long oid = jdbc.queryForObject("SELECT order_id FROM order_promotion WHERE promotion_id=?", Long.class, id);
        String cancel = "/api/orders/" + oid + "/CANCEL";
        assertEquals(List.of(200,409), race(() -> statusOf(seller, post(cancel)), () -> statusOf(seller, post(cancel))));
        assertEquals(1, remaining(id));
        assertEquals(2, items.selectById(item.id).stock);
        request(buyer, buy(id, 1, "try_again"), 200);
    }

    @Test void regularAndFlashShareLastItem() throws Exception {
        long id = offer("FLASH", 1, 0);
        request(buyer, body(post("/api/orders"), Map.of("itemId", item.id, "quantity", 1,
                "expectedPrice", item.price, "requestId", "reserving")), 200);
        var regular = body(post("/api/orders"), Map.of("itemId", item.id, "quantity", 1,
                "expectedPrice", item.price, "requestId", "ordinary"));
        var result = race(() -> statusOf(buyer, regular), () -> statusOf(other, buy(id,1,"sale_last")));
        assertEquals(List.of(200,409), result);
        assertEquals(0, items.selectById(item.id).stock);
        int uses = jdbc.queryForObject("SELECT COUNT(*) FROM order_promotion WHERE promotion_id=?", Integer.class, id);
        assertEquals(1, remaining(id) + uses);
    }

    @Test void onePerPersonAndDiscountedPayment() throws Exception {
        long id = offer("FLASH", 2, 0);
        long oid = request(buyer, buy(id,1,"flash_001"),200).get("id").asLong();
        request(buyer, buy(id,1,"flash_002"),409);
        assertEquals(1, remaining(id));
        request(seller, post("/api/orders/" + oid + "/ACCEPT"), 200);
        fund("25", 200);
        request(buyer, post("/api/wallet/payments/" + oid), 200);
        assertEquals(.10, request(buyer, get("/api/wallet"), 200).get("balance").asDouble(), .001);
        assertEquals("FLASH", request(buyer, get("/api/orders"), 200).at("/rows/0/info/promotionKind").asText());
    }

    @Test void couponDoesNotApplyToAnotherItemOrClientSuppliedDiscount() throws Exception {
        long id = offer("COUPON", 1, 0);
        request(buyer, put("/api/promotions/" + id + "/claim"), 200);
        Item second = catalog.save(sellerId, null, new Form("镜子", "磨砂", Category.LIFE, Quality.GOOD,
                "书店", "0", item.price, 1, null, null));
        var data = new HashMap<String,Object>(Map.of("itemId", second.id, "quantity", 1,
                "expectedPrice", item.price, "requestId", "bad_coupon", "promotionId", id));
        request(buyer, body(post("/api/orders"), data), 400);
        assertEquals(1, items.selectById(second.id).stock);
        data.put("itemId", item.id);
        data.put("discount", 28);
        request(buyer, body(post("/api/orders"), data), 400);
        assertEquals(2, items.selectById(item.id).stock);
    }

    @Test void dashboardHasSevenDaysAndOnlyCompletedSales() throws Exception {
        String path = "/api/admin/insights";
        request(buyer, get(path), 403);
        var before = request(admin, get(path), 200);
        assertEquals(7, before.path("days").size());
        assertFalse(before.path("categories").isEmpty());
        long id = offer("FLASH", 1, 0);
        long oid = request(buyer, buy(id,1,"flash_003"),200).get("id").asLong();
        request(seller, post("/api/orders/" + oid + "/ACCEPT"), 200);
        assertEquals(before, request(admin, get(path), 200));
        request(buyer, post("/api/orders/" + oid + "/COMPLETE"), 200);
        var after = request(admin, get(path), 200);
        assertEquals(24.9, after.at("/days/6/amount").asDouble() - before.at("/days/6/amount").asDouble(), .001);
        assertTrue(after.at("/days/6/registrations").asInt() >= 2);
    }
}
