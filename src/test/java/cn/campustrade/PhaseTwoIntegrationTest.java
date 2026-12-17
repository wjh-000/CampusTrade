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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static cn.campustrade.catalog.CatalogService.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:phase_two;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.profiles.active=local", "trade.scan-ms=600000", "logging.level.root=WARN"})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PhaseTwoIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CatalogService catalog;
    @Autowired OrderService orders;
    @Autowired JdbcTemplate jdbc;
    @Autowired ItemMapper items;

    @Autowired cn.campustrade.wallet.WalletService settlement;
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

    private long order(boolean accept) throws Exception {
        long id = orders.place(buyerId, new OrderService.Checkout(
                item.id, 1, item.price, UUID.randomUUID().toString())).id;
        if (accept) request(seller, post("/api/orders/" + id + "/ACCEPT"), 200);
        return id;
    }

    private void fund(String amount, int expected) throws Exception {
        request(buyer, body(post("/api/wallet/top-ups"),
                Map.of("amount", new BigDecimal(amount), "requestId", "deposit_01")), expected);
    }

    private void balance(String token, String amount, int count) throws Exception {
        var value = request(token, get("/api/wallet"), 200);
        assertEquals(0, new BigDecimal(amount).compareTo(value.get("balance").decimalValue()));
        assertEquals(count, value.at("/entries/total").asInt());
        if (count > 0) assertEquals(0, value.at("/entries/rows/0/balanceAfter").decimalValue()
                .compareTo(value.get("balance").decimalValue()));
    }

    private String payment(long id) { return "/api/wallet/payments/" + id; }
    private String support(long id) { return "/api/support/" + id; }

    private long complete(boolean pay) throws Exception {
        long id = order(true);
        if (pay) {
            fund("100", 200);
            request(buyer, post(payment(id)), 200);
        }
        request(buyer, post("/api/orders/" + id + "/COMPLETE"), 200);
        return id;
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

    @Test void topUpIsPrivateValidatedAndIdempotent() throws Exception {
        request(null, get("/api/wallet"), 401);
        fund("0", 400);
        fund("0.001", 400);
        fund("10001", 400);
        fund("50.40", 200);
        fund("50.4", 200);
        fund("49", 409);
        balance(buyer, "50.40", 1);
        balance(seller, "0", 0);
    }

    @Test void insufficientBalanceDoesNotLeavePaymentOrLedger() throws Exception {
        long id = order(false);
        request(buyer, post(payment(id)), 409);
        request(seller, post("/api/orders/" + id + "/ACCEPT"), 200);
        request(seller, post(payment(id)), 403);
        request(other, post(payment(id)), 403);
        fund("20", 200);
        request(buyer, post(payment(id)), 409);
        balance(buyer, "20", 1);
        assertNull(request(buyer, get("/api/orders"), 200).at("/rows/0/info/payment").textValue());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM payment WHERE order_id=?", Integer.class, id));
    }

    @Test void concurrentPaymentAndAdminCancellationOnlyMoveMoneyOnce() throws Exception {
        long id = order(true);
        fund("100", 200);
        Callable<Integer> pay = () -> statusOf(buyer, post(payment(id)));
        assertEquals(List.of(200, 200), race(pay, pay));
        balance(buyer, "70.10", 2);
        assertEquals(29.9, request(seller, get("/api/wallet"), 200).get("receivable").asDouble());
        request(admin, post("/api/admin/orders/" + id + "/cancel"), 200);
        request(buyer, post("/api/orders/" + id + "/CANCEL"), 409);
        request(buyer, post(payment(id)), 409);
        balance(buyer, "100", 3);
        assertEquals(2, items.selectById(item.id).stock);
    }

    @Test void concurrentDifferentOrdersCannotOverdrawOneWallet() throws Exception {
        long a = order(true);
        long b = order(true);
        fund("30", 200);
        assertEquals(List.of(200, 409), race(() -> statusOf(buyer, post(payment(a))),
                () -> statusOf(buyer, post(payment(b)))));
        balance(buyer, "0.10", 2);
    }

    @Test void protectionExpiresExactlyAtBoundary() throws Exception {
        long id = complete(true);
        long due = request(buyer, get("/api/orders"), 200).at("/rows/0/info/releaseAt").asLong();
        assertTrue(due > System.currentTimeMillis());
        settlement.releaseDue(id, due - 1);
        balance(seller, "0", 0);
        settlement.releaseDue(id, due);
        settlement.releaseDue(id, due);
        balance(seller, "29.9", 1);
        request(buyer, post(payment(id) + "/release"), 409);
        request(buyer, multipart(support(id)).param("reason", "已结算"), 409);
    }

    @Test void schedulerOnlyCreditsDuePaymentsOnce(@Autowired cn.campustrade.wallet.SettlementJob job)
            throws Exception {
        long id = complete(true);
        job.run();
        balance(seller, "0", 0);
        jdbc.update("UPDATE payment SET release_at=1 WHERE order_id=?", id);
        job.run();
        job.run();
        balance(seller, "29.90", 1);
        assertEquals("SETTLED", request(seller, get("/api/orders?selling=true"), 200)
                .at("/rows/0/info/payment").asText());
    }

    @Test void earlyReleaseIsBuyerOnlyAndFinal() throws Exception {
        long id = complete(true);
        String path = payment(id) + "/release";
        request(seller, post(path), 403);
        request(buyer, post(path), 200);
        request(buyer, post(path), 409);
        balance(seller, "29.90", 1);
        request(buyer, multipart(support(id)).param("reason", "售后"), 409);
    }

    @Test void completedOrdersAllowOneRatingEachAndHideAuthors() throws Exception {
        long id = order(true);
        String path = "/api/reviews/" + id;
        var good = Map.of("stars", 5, "body", "卖家守约");
        request(buyer, body(post(path), good), 409);
        request(buyer, post("/api/orders/" + id + "/COMPLETE"), 200);
        request(admin, body(post(path), good), 403);
        request(buyer, body(post(path), Map.of("stars", 6, "body", "无效")), 400);
        request(buyer, body(post(path), Map.of("stars", 5, "body", " ")), 400);
        request(buyer, body(post(path), good), 200);
        request(buyer, body(post(path), good), 409);
        request(seller, body(post(path), Map.of("stars", 2, "body", "迟到")), 200);
        var rep = request(other, get("/api/reputation/" + sellerId), 200);
        assertEquals(82, rep.path("credit").asInt());
        assertTrue(rep.at("/reviews/rows/0/asSeller").asBoolean());
        assertEquals("卖家守约", rep.at("/reviews/rows/0/body").asText());
        assertFalse(rep.toString().contains("authorId"));
        assertFalse(rep.toString().contains("orderId"));
        assertEquals(78, request(seller, get("/api/reputation/" + buyerId), 200).path("credit").asInt());
        assertTrue(request(buyer, get("/api/orders"), 200).at("/rows/0/info/reviewed").asBoolean());
    }

    private Map<String, Object> verdict(boolean approve, long version) {
        return Map.of("approve", approve, "reason", "核对交接情况", "version", version);
    }

    @Test void disputesFreezeFundsAndProofIsPrivate() throws Exception {
        long id = complete(true);
        String path = support(id);
        var image = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", image);
        var file = new MockMultipartFile("file", "proof.png", "image/png", image.toByteArray());
        request(seller, multipart(path).param("reason", "申请"), 403);
        request(buyer, multipart(path).file(file).param("reason", "缺少配件"), 200);
        request(buyer, multipart(path).param("reason", "重复"), 409);
        request(other, get(path), 404);
        request(other, get(path + "/proof"), 404);
        request(null, get(path + "/proof"), 401);
        for (String auth : List.of(buyer, seller, admin)) {
            var res = mvc.perform(get(path + "/proof").header("Authorization", auth))
                    .andExpect(status().isOk()).andReturn().getResponse();
            assertEquals("image/png", res.getContentType());
            assertTrue(res.getHeader("Cache-Control").contains("no-store"));
        }
        long old = request(buyer, get(path), 200).path("updatedAt").asLong();
        request(seller, body(patch(path), Map.of("approve", false, "reason", "需要核对")), 200);
        var ticket = request(admin, get(path), 200);
        assertEquals("DISPUTED", ticket.path("state").asText());
        assertEquals("FROZEN", ticket.path("payment").asText());
        settlement.releaseDue(id, Long.MAX_VALUE);
        request(buyer, post(payment(id) + "/release"), 409);
        String decide = "/api/admin/support/" + id;
        request(buyer, body(patch(decide), verdict(true, old)), 403);
        request(admin, body(patch(decide), verdict(true, old)), 409);
        var approval = verdict(true, ticket.path("updatedAt").asLong());
        request(admin, body(patch(decide), approval), 200);
        request(admin, body(patch(decide), approval), 409);
        balance(buyer, "100", 3);
        balance(seller, "0", 0);
        assertEquals(1, items.selectById(item.id).stock, "售后不自动重新上架实物");
    }

    @Test void supportAndImmediateReleaseAreMutuallyExclusive() throws Exception {
        long id = complete(true);
        assertEquals(List.of(200, 409), race(
                () -> statusOf(buyer, multipart(support(id)).param("reason", "缺件")),
                () -> statusOf(buyer, post(payment(id) + "/release"))));
        var info = request(buyer, get("/api/orders"), 200).at("/rows/0/info");
        if ("FROZEN".equals(info.path("payment").asText())) {
            request(seller, body(patch(support(id)), Map.of("approve", true, "reason", "同意")), 200);
            balance(buyer, "100", 3);
            balance(seller, "0", 0);
        } else {
            assertEquals("SETTLED", info.path("payment").asText());
            balance(seller, "29.90", 1);
            balance(buyer, "70.10", 2);
        }
    }

    @Test void rejectionSettlesToSellerAndCannotRefundLater() throws Exception {
        long id = complete(true);
        request(buyer, multipart(support(id)).param("reason", "质量"), 200);
        var ticket = request(admin, get(support(id)), 200);
        request(admin, body(patch("/api/admin/support/" + id),
                verdict(false, ticket.path("updatedAt").asLong())), 200);
        request(seller, body(patch(support(id)), Map.of("approve", true, "reason", "同意")), 409);
        balance(seller, "29.90", 1);
        balance(buyer, "70.10", 2);
    }

    @Test void sellerCanRefundOnceWithoutAdmin() throws Exception {
        long id = complete(true);
        request(buyer, multipart(support(id)).param("reason", "缺件"), 200);
        var agree = Map.of("approve", true, "reason", "已当面收回物品");
        request(seller, body(patch(support(id)), agree), 200);
        request(seller, body(patch(support(id)), agree), 409);
        balance(buyer, "100", 3);
        balance(seller, "0", 0);
        assertEquals("REFUNDED", request(buyer, get(support(id)), 200).path("payment").asText());
    }

    @Test void differentAdminsCannotIssueConflictingDecisions() throws Exception {
        String name = "audit" + UUID.randomUUID().toString().substring(0, 8);
        accounts.create(name, "Campus@123", "测试审核员", "东校区", "ADMIN");
        String second = "Bearer " + login(name).path("token").asText();
        long id = complete(true);
        request(buyer, multipart(support(id)).param("reason", "缺少配件"), 200);
        long version = request(seller, get(support(id)), 200).path("updatedAt").asLong();
        String path = "/api/admin/support/" + id;
        assertEquals(List.of(200, 409), race(
                () -> statusOf(admin, body(patch(path), verdict(true, version))),
                () -> statusOf(second, body(patch(path), verdict(false, version)))));
        var state = request(buyer, get(support(id)), 200).path("state").asText();
        if (state.equals("APPROVED")) {
            balance(buyer, "100", 3);
            balance(seller, "0", 0);
        } else {
            assertEquals("REJECTED", state);
            balance(buyer, "70.10", 2);
            balance(seller, "29.90", 1);
        }
    }

    @Test void offlineSaleCannotCreateRefundMoney() throws Exception {
        long id = complete(false);
        var bad = new MockMultipartFile("file", "bad.jpg", "image/jpeg", new byte[]{1,2});
        request(buyer, multipart(support(id)).file(bad).param("reason", "问题"), 400);
        request(buyer, multipart(support(id)).param("reason", "问题"), 200);
        var response = Map.of("approve", true, "reason", "同意");
        request(buyer, body(patch(support(id)), response), 403);
        request(seller, body(patch(support(id)), response), 200);
        assertEquals("APPROVED", request(buyer, get(support(id)), 200).path("state").asText());
        balance(seller, "0", 0);
        balance(buyer, "0", 0);
    }

    @Test void timeLimitAndInvalidProofCannotFreezeMoney() throws Exception {
        long id = complete(true);
        var bad = new MockMultipartFile("file", "bad.jpg", "image/jpeg", new byte[]{1,2});
        request(buyer, multipart(support(id)).file(bad).param("reason", "问题"), 400);
        jdbc.update("UPDATE trade_order SET updated_at=1 WHERE id=?", id);
        request(buyer, multipart(support(id)).param("reason", "超过时间"), 409);
        assertEquals("PROTECTED", request(buyer, get("/api/orders"), 200).at("/rows/0/info/payment").asText());
    }

    private long report(String auth) throws Exception {
        String path = "/api/reports/" + item.id;
        var input = Map.of("version", 0, "reason", "描述不符");
        request(seller, body(post(path), input), 400);
        request(auth, body(post(path), input), 200);
        request(auth, body(post(path), input), 409);
        return request(auth, get("/api/reports"), 200).at("/rows/0/id").asLong();
    }

    @Test void reportHandlingIsPrivateAndSnapshotSurvivesEdits() throws Exception {
        long id = report(buyer);
        String path = "/api/admin/reports/" + id;
        var input = Map.of("action", "BLOCK", "reason", "已核对");
        request(buyer, get("/api/admin/reports"), 403);
        request(buyer, body(patch(path), input), 403);
        assertEquals(0, request(seller, get("/api/reports"), 200).path("total").asLong());
        catalog.save(sellerId, item.id, new Form("新标题", "描述", Category.LIFE, Quality.GOOD,
                "书店", "1", item.price, 2, 0, null));
        assertEquals("台灯", request(buyer, get("/api/reports"), 200).at("/rows/0/title").asText());
        request(admin, body(patch(path), input), 200);
        request(admin, body(patch(path), input), 409);
        request(null, get("/api/items/" + item.id), 404);
        assertEquals("BLOCK", request(buyer, get("/api/reports"), 200).at("/rows/0/state").asText());
        request(seller, patch("/api/items/" + item.id + "?active=true"), 403);
    }

    @Test void suspensionRevokesOldTokensEvenAfterReactivation() throws Exception {
        long id = report(buyer);
        request(admin, body(patch("/api/admin/reports/" + id),
                Map.of("action", "SUSPEND", "reason", "重复违规")), 200);
        request(seller, get("/api/me"), 401);
        request(admin, patch("/api/admin/users/" + sellerId + "?enabled=true"), 200);
        request(seller, get("/api/me"), 401);
        assertEquals("BLOCKED", items.selectById(item.id).status);
    }

    @Test void moderatorCannotReviewOwnReportAndDismissDoesNotBlockItem() throws Exception {
        var action = Map.of("action", "DISMISS", "reason", "证据不足");
        long own = report(admin);
        request(admin, body(patch("/api/admin/reports/" + own), action), 403);
        long id = report(buyer);
        request(admin, body(patch("/api/admin/reports/" + id), action), 200);
        assertEquals("ACTIVE", items.selectById(item.id).status);
    }
}
