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
        "spring.datasource.url=jdbc:h2:mem:phase_four;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.profiles.active=local", "trade.scan-ms=600000", "logging.level.root=WARN"})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PhaseFourIntegrationTest {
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


    private JsonNode apply(String token, String school) throws Exception {
        return request(token,body(post("/api/me/enrollment"),Map.of("school",school)),200);
    }

    private MockHttpServletRequestBuilder review(long id, String decision, int version) throws Exception {
        return body(patch("/api/admin/enrollments/" + id),Map.of("decision",decision,"version",version));
    }

    @Test void sameSchoolNeedsTwoIndependentApprovals() throws Exception {
        String feed = "/api/community/items?feed=SCHOOL";
        request(null,get(feed),401);
        request(buyer,get(feed),403);
        request(buyer,review(sellerId,"APPROVE",0),403);
        String school = "示范大学" + buyerId;
        apply(buyer,school);
        apply(seller,school);
        request(admin,review(buyerId,"APPROVE",0),200);
        assertEquals(0,request(buyer,get(feed),200).get("total").asInt());
        request(admin,review(sellerId,"APPROVE",0),200);
        assertEquals(item.id.longValue(),request(buyer,get(feed),200).at("/rows/0/id").asLong());
        var profile = request(buyer,get("/api/community/sellers/" + sellerId),200);
        assertTrue(profile.get("verified").asBoolean());
        assertFalse(profile.has("school"));
        request(admin,review(sellerId,"REVOKE",1),200);
        assertEquals(0,request(buyer,get(feed),200).get("total").asInt());
    }

    @Test void staleReviewCannotApproveResubmission() throws Exception {
        apply(buyer,"示范大学");
        request(buyer,body(post("/api/me/enrollment"),Map.of("school","另一学校")),409);
        request(admin,review(buyerId,"REJECT",0),200);
        var newForm = apply(buyer,"另一学校");
        assertEquals(2,newForm.get("version").asInt());
        request(admin,review(buyerId,"APPROVE",0),409);
        request(admin,review(buyerId,"APPROVE",2),200);
        assertEquals("VERIFIED",request(buyer,get("/api/me/enrollment"),200).get("state").asText());
    }

    private Item publishItem(String title, String price) {
        return catalog.save(sellerId,null,new Form(title,"自用",Category.LIFE,Quality.GOOD,
                "教学楼","1",new BigDecimal(price),1,null,null));
    }

    private int unread() throws Exception {
        return request(buyer,get("/api/notices/unread"),200).asInt();
    }

    @Test void followsAreUniqueAndOnlyNewListingsNotify() throws Exception {
        String path = "/api/community/follows/" + sellerId;
        request(seller,put(path),400);
        assertEquals(List.of(200,200),race(() -> statusOf(buyer,put(path)),() -> statusOf(buyer,put(path))));
        assertEquals(1,request(buyer,get("/api/community/follows"),200).get("total").asInt());
        Item second = publishItem("迷你风扇","30");
        assertEquals(1,unread());
        String feed = "/api/community/items?feed=FOLLOWING";
        assertEquals(second.id.longValue(),request(buyer,get(feed),200).at("/rows/0/id").asLong());
        request(buyer,delete(path),200);
        publishItem("电源线","5");
        assertEquals(1,unread());
        assertEquals(0,request(buyer,get(feed),200).get("total").asInt());
    }

    @Test void wantedChecksKeywordBudgetAndOwnership() throws Exception {
        String path = "/api/community/wants";
        var demand = Map.of("category","LIFE","keyword","台灯","budget",25);
        for (int i=0;i<2;i++) request(buyer,body(post(path),demand),200);
        publishItem("超预算台灯","25.01");
        publishItem("插线板","10");
        assertEquals(0,unread());
        Item second = publishItem("小台灯","25");
        assertEquals(1,unread());
        var rows = request(buyer,get(path+"?mine=true"),200).get("rows");
        for (var row : rows) {
            long id = row.get("id").asLong();
            String feed = "/api/community/items?feed=MATCHES&wantedId=" + id;
            var matches = request(buyer,get(feed),200);
            assertTrue(matches.get("rows").findValuesAsText("id").contains(second.id.toString()));
            assertFalse(matches.get("rows").findValuesAsText("id").contains(item.id.toString()));
            request(seller,delete(path+"/"+id),404);
            request(buyer,delete(path+"/"+id),200);
            request(buyer,get(feed),404);
        }
        publishItem("小台灯","22");
        assertEquals(1,unread());
    }

    private Map<String,Object> pack(Long first, Long last) {
        return Map.of("title","宿舍套装","location","校门","days",7,"total",35,"itemIds",List.of(last,first));
    }

    private long create(Item second) throws Exception {
        return request(seller,body(post("/api/bundles"),pack(item.id,second.id)),200).get("id").asLong();
    }

    private MockHttpServletRequestBuilder buy(long id, String key) throws Exception {
        return body(post("/api/bundles/"+id+"/orders"),Map.of("requestId",key,"expectedTotal",35));
    }

    private long purchase(long id, String key) throws Exception {
        return request(buyer,buy(id,key),200).get("id").asLong();
    }

    @Test void bundleValidatesOwnerDistinctLinesAndTotal() throws Exception {
        Item second = publishItem("书架","12");
        request(buyer,body(post("/api/bundles"),pack(item.id,second.id)),403);
        request(seller,body(post("/api/bundles"),pack(item.id,item.id)),400);
        Item cheap = publishItem("杯子","1");
        request(seller,body(post("/api/bundles"),pack(item.id,cheap.id)),400);
        long id = create(second);
        request(buyer,delete("/api/bundles/"+id),403);
        request(seller,buy(id,"self_order"),400);
        request(seller,delete("/api/bundles/"+id),200);
        request(buyer,buy(id,"closed_01"),409);
    }

    @Test void expiredOrRepricedBundleCannotBeBoughtFromOldPage() throws Exception {
        Item second = publishItem("书架","12");
        long id = create(second);
        jdbc.update("UPDATE graduation_bundle SET ends_at=1 WHERE id=?",id);
        request(buyer,buy(id,"expired_pack"),409);
        long fresh = create(second);
        jdbc.update("UPDATE item SET price=20 WHERE id=?",second.id);
        request(buyer,buy(fresh,"updated_pack"),409);
        var list = request(buyer,get("/api/bundles?size=50"),200).get("rows");
        assertFalse(list.findValuesAsText("id").contains(String.valueOf(fresh)));
        assertEquals(2,items.selectById(item.id).stock);
        assertEquals(1,items.selectById(second.id).stock);
    }

    @Test void laterItemFailureRollsBackEveryReservation() throws Exception {
        Item second = publishItem("书架","12");
        long id = create(second);
        request(other,body(post("/api/orders"),Map.of("itemId",second.id,"quantity",1,
                "expectedPrice",12,"requestId","individual_" + id)),200);
        request(buyer,buy(id,"sold_out"),409);
        assertEquals(2, items.selectById(item.id).stock);
        assertEquals(0, items.selectById(second.id).stock);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM trade_order WHERE buyer_id=?",Integer.class,buyerId));
    }

    @Test void bundleRaceOneWinnerAndExpiryRestoresAll() throws Exception {
        Item second = publishItem("书架","12");
        long id = create(second);
        var codes = race(() -> statusOf(buyer,buy(id,"reserving")), () -> statusOf(other,buy(id,"another_" + id)));
        assertEquals(List.of(200,409),codes);
        assertEquals(1,items.selectById(item.id).stock);
        assertEquals(0,items.selectById(second.id).stock);
        long oid = jdbc.queryForObject("SELECT order_id FROM bundle_purchase WHERE bundle_id=?",Long.class,id);
        orders.expire(oid,System.currentTimeMillis()+3600000);
        orders.expire(oid,System.currentTimeMillis()+3600000);
        assertEquals(2,items.selectById(item.id).stock);
        assertEquals(1,items.selectById(second.id).stock);
        purchase(id,"new_order");
    }

    @Test void bundleRetrySingleWalletPaymentAndSales() throws Exception {
        Item second = publishItem("书架","12");
        long id = create(second);
        long oid = purchase(id,"pack_001");
        assertEquals(oid,purchase(id,"pack_001"));
        assertEquals(2,request(buyer,get("/api/orders"),200).at("/rows/0/bundleLines").size());
        request(buyer,body(post("/api/orders"),Map.of("itemId",item.id,"quantity",1,
                "expectedPrice",35,"requestId","pack_001")),409);
        request(seller,post("/api/orders/"+oid+"/ACCEPT"),200);
        fund("40",200);
        request(buyer,post("/api/wallet/payments/"+oid),200);
        assertEquals(5,request(buyer,get("/api/wallet"),200).get("balance").asInt());
        request(buyer,post("/api/orders/"+oid+"/COMPLETE"),200);
        assertEquals(1,items.selectById(item.id).sales);
        assertEquals(1,items.selectById(second.id).sales);
        assertEquals("SOLD",request(seller,get("/api/bundles?mine=true"),200).at("/rows/0/state").asText());
    }

    @Test void assistantRequiresLoginAndDoesNotInventPrice() throws Exception {
        String path = "/api/assistant/listing";
        var query = Map.of("title","唯一小木架" + buyerId,"category","LIFE","quality","GOOD","facts","缺一颗螺丝");
        request(null,body(post(path),query),401);
        var none = request(buyer,body(post(path),query),200);
        assertEquals(0,none.get("samples").asInt());
        assertTrue(none.get("estimate").isNull());
        assertTrue(none.get("draft").asText().contains("缺一颗螺丝"));
        publishItem(query.get("title"),"23.50");
        assertEquals(23.5,request(buyer,body(post(path),query),200).get("estimate").asDouble());
        assertEquals(0,request(seller,body(post(path),query),200).get("samples").asInt());
    }

    @Test void helpRetrievesOnlySupportedAnswers() throws Exception {
        String path = "/api/assistant/help";
        var known = request(buyer,body(post(path), Map.of("question","我想申请售后，如何退款？")),200);
        assertEquals("售后",known.get("topic").asText());
        var unknown = request(buyer,body(post(path),Map.of("question","明天天气怎么样")),200);
        assertEquals("未命中",unknown.get("topic").asText());
        request(buyer,body(post(path),Map.of("question"," ")),400);
    }
}
