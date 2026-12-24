package cn.campustrade;

import cn.campustrade.catalog.CatalogService;
import cn.campustrade.catalog.MarketCache;
import org.springframework.transaction.support.TransactionTemplate;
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
        "spring.datasource.url=jdbc:h2:mem:platform_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.profiles.active=local", "trade.scan-ms=600000", "logging.level.root=WARN"})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PlatformIntegrationTest {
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


    @Test void smartSearchAppliesBudgetAndDoesNotLeakHiddenItems() throws Exception {
        String id = item.id.toString();
        String path="/api/items/discover";
        assertTrue(request(null,get(path).param("q","30元以内适合考研的台灯"),200).findValuesAsText("id").contains(id));
        assertFalse(request(null,get(path).param("q","20元以下台灯"),200).findValuesAsText("id").contains(id));
        assertFalse(request(null,get("/api/items/cursor?before="+id),200).findValuesAsText("id").contains(id));
        catalog.status(sellerId,item.id,false,false);
        assertFalse(request(null,get(path).param("q","台灯"),200).findValuesAsText("id").contains(id));
    }

    @Test void rollbackIncludesAuditAndTokenVersion() throws Exception {
        String path="/api/admin/users/batch";
        Long adminId=jdbc.queryForObject("SELECT id FROM account WHERE username='admin'",Long.class);
        var batch=Map.of("ids",List.of(sellerId,buyerId),"enabled",false);
        request(other,body(post(path),batch),403);
        request(admin,body(post(path),Map.of("ids",List.of(sellerId,Long.MAX_VALUE),"enabled",false)),400);
        request(seller,get("/api/me"),200);
        request(admin,body(post(path),Map.of("ids",List.of(adminId),"enabled",false)),400);
        long before=request(admin,get("/api/admin/audit"),200).get("total").asLong();
        request(admin,body(post(path),batch),200);
        request(seller,get("/api/me"),401);
        assertEquals(before+2,request(admin,get("/api/admin/audit"),200).get("total").asLong());
        request(buyer,get("/api/admin/checks"),401);
    }

    @Test void cacheStatisticsAreAdminOnlyAndAggregate() throws Exception {
        String path = "/api/admin/cache";
        request(null, get(path), 401);
        request(buyer, get(path), 403);
        var start = request(admin, get(path), 200);
        for (int i = 0; i < 2; i++) request(null, get("/api/items/" + item.id), 200);
        var sample = request(admin, get(path), 200);
        assertEquals("Caffeine", sample.path("backend").asText());
        for (String counter : List.of("/detail/hits", "/detail/loads")) {
            assertEquals(start.at(counter).asLong() + 1, sample.at(counter).asLong());
        }
        assertFalse(sample.toString().contains("ct:v1:"));
        assertFalse(sample.toString().contains(item.title));
    }

    @Test void onlyCommittedEditsDropTheCachedPrice(@Autowired MarketCache cache,
                                                     @Autowired TransactionTemplate tx) {
        var change = new Form("台灯", "磨砂", Category.LIFE, Quality.GOOD,
                "书店", "0", BigDecimal.TEN, 2, item.version, null);
        cache.detail(item.id);
        long loads = cache.snapshot().detail().loads();
        tx.executeWithoutResult(status -> {
            catalog.save(sellerId, item.id, change);
            status.setRollbackOnly();
        });
        assertEquals(0, item.price.compareTo(cache.detail(item.id).price));
        assertEquals(loads, cache.snapshot().detail().loads());
        catalog.save(sellerId, item.id, change);
        assertEquals(0, BigDecimal.TEN.compareTo(cache.detail(item.id).price));
        assertEquals(loads + 1, cache.snapshot().detail().loads());
    }

    @Test void reconciliationFlagsDriftWithoutRepair() throws Exception {
        String path="/api/admin/checks?refresh=true";
        request(buyer,get(path),403);
        int initial=request(admin,get(path),200).at("/issues/库存与销量").asInt();
        jdbc.update("UPDATE item SET stock=stock+1 WHERE id=?",item.id);
        try {
            assertEquals(initial+1,request(admin,get(path),200).at("/issues/库存与销量").asInt());
            assertEquals(3,items.selectById(item.id).stock);
        } finally { jdbc.update("UPDATE item SET stock=stock-1 WHERE id=?",item.id); }
    }

    @Test void moderationIsAdvisoryAndClearedAfterCorrection() throws Exception {
        var flagged=catalog.save(sellerId,item.id,new Form("台灯","先付定金",Category.LIFE,Quality.GOOD,
                "东门","0",BigDecimal.TEN,2,item.version,null));
        request(seller,get("/api/admin/hints"),403);
        assertTrue(request(admin,get("/api/admin/hints"),200).findValuesAsText("id").contains(item.id.toString()));
        assertEquals("ACTIVE",flagged.status);
        catalog.save(sellerId,item.id,new Form("台灯","当面验货",Category.LIFE,Quality.GOOD,
                "东门","0",BigDecimal.TEN,2,flagged.version,null));
        assertFalse(request(admin,get("/api/admin/hints"),200).findValuesAsText("id").contains(item.id.toString()));
    }

    @Test void acceptsBoundedDatesAndCountsRefunds() throws Exception {
        String path="/api/admin/insights";
        request(admin,get(path+"?from=2025-01-01&to=2025-05-01"),400);
        request(admin,get(path+"?from=2025-03-10&to=2025-03-01"),400);
        var days=request(admin,get(path+"?from=2025-03-01&to=2025-03-01"),200).get("days");
        assertEquals(1,days.size());
        assertEquals(0,days.get(0).get("refunds").asInt());
        long oid=orders.place(buyerId,new OrderService.Checkout(item.id,1,item.price,"order-refund")).id;
        String order="/api/orders/"+oid;
        request(seller,post(order+"/ACCEPT"),200);
        request(buyer,body(post("/api/wallet/top-ups"),Map.of("requestId","test_deposit","amount",40)),200);
        request(buyer,post("/api/wallet/payments/"+oid),200);
        request(buyer,post(order+"/CANCEL"),200);
        var refunds=request(admin,get(path),200).get("days").get(6);
        assertTrue(refunds.get("refunds").asDouble()>=29.90);
    }

    @Test void singleSaleContributesActualUnitPrice() throws Exception {
        item=catalog.save(sellerId,null,new Form("无重复样例九九", "有使用痕迹", Category.TRAVEL,Quality.GOOD,
                "楼下","1",BigDecimal.TEN,2,null,null));
        long id=orders.place(buyerId,new OrderService.Checkout(item.id,2,item.price,"order-samples")).id;
        request(seller,post("/api/orders/"+id+"/ACCEPT"),200);
        request(buyer,post("/api/orders/"+id+"/COMPLETE"),200);
        var response=request(other,body(post("/api/assistant/listing"),Map.of("title",item.title,
                "quality","GOOD","category","TRAVEL")),200);
        assertEquals(1,response.get("soldSamples").asInt());
        assertEquals(10,response.get("estimate").asInt());
    }

    @Test void sharedFavoritesAddANeighborSignal() throws Exception {
        Item candidate=catalog.save(sellerId,null,new Form("相似用户的推荐", "完好",Category.TRAVEL,Quality.GOOD,
                "楼下","2",BigDecimal.ONE,1,null,null));
        request(other,put("/api/favorites/"+item.id),200);
        request(other,put("/api/favorites/"+candidate.id),200);
        request(buyer,put("/api/favorites/"+item.id),200);
        var choices=request(buyer,get("/api/me/recommendations"),200);
        assertTrue(choices.findValuesAsText("id").contains(candidate.id.toString()));
    }

    @Test void rateLimitOnlyBlocksCurrentCaller() throws Exception {
        for (int i=0;i<40;i++) request(buyer,body(post("/api/bids"),Map.of("itemId",0,"amount",1)),400);
        request(buyer,body(post("/api/bids"),Map.of("itemId",0,"amount",1)),429);
        request(seller,body(post("/api/bids"),Map.of("itemId",0,"amount",1)),400);
    }

    @Test void multiIntentAndRiskExamples() throws Exception {
        var answer=request(buyer,body(post("/api/assistant/help"),Map.of("question","怎么议价，怎么生成取货码")),200);
        assertTrue(answer.get("topic").asText().contains("议价"));
        assertTrue(answer.get("topic").asText().contains("取货码"));
        assertFalse(answer.get("answer").asText().contains("\\n"));
        var product=catalog.save(sellerId,null,new Form("书包","先给我转一笔小保证金",Category.LIFE,Quality.GOOD,
                "东门","1",BigDecimal.TEN,1,null,null));
        assertTrue(request(admin,get("/api/admin/hints"),200).findValuesAsText("id").contains(product.id.toString()));
    }

    @Test void duplicateQueueDeliveriesOnlyEmitOneNotification() throws Exception {
        request(buyer,put("/api/community/follows/"+sellerId),200);
        var worker=new cn.campustrade.ops.QueueWorker(null,jdbc,
                new cn.campustrade.ops.Delivery(jdbc,community,true),orders,items);
        jdbc.update("INSERT INTO trade_task(kind,target_id,due_at) VALUES('LISTED',?,0)",item.id);
        String key=jdbc.queryForObject("SELECT id FROM trade_task WHERE target_id=?",Long.class,item.id).toString();
        worker.consume(key);
        worker.consume(key);
        assertEquals(1,request(buyer,get("/api/notices/unread"),200).asInt());
    }

    @Autowired CommunityMapper community;
}
