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
        "spring.datasource.url=jdbc:h2:mem:phase_six;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.profiles.active=local", "trade.scan-ms=600000", "logging.level.root=WARN"})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PhaseSixIntegrationTest {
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


    private int unread() throws Exception {
        return request(buyer,get("/api/notices/unread"),200).asInt();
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


    @Autowired cn.campustrade.order.Handover handover;

    private long place(int quantity) {
        return orders.place(buyerId,new OrderService.Checkout(item.id,quantity,item.price,UUID.randomUUID().toString())).id;
    }

    private String accept() throws Exception {
        String path = "/api/orders/"+place(1);
        request(seller,post(path+"/ACCEPT"),200);
        return path;
    }

    @Test void disabledSellerDisappearsEvenAfterCacheWarmup() throws Exception {
        var path = "/api/items/"+item.id;
        request(null,get(path),200);
        request(null,get("/api/items/hot"),200);
        request(admin,patch("/api/admin/users/"+sellerId+"?enabled=false"),200);
        request(null,get(path),404);
        for (String endpoint : List.of("/api/items/hot","/api/items","/api/showcase?seller="+sellerId))
            assertFalse(request(buyer,get(endpoint),200).findValuesAsText("id").contains(item.id.toString()));
        request(admin,patch("/api/admin/users/"+sellerId+"?enabled=true"),200);
        request(null,get(path),200);
    }

    @Test void budgetCrossingAndRelistingLinkToItem() throws Exception {
        for (int i=0;i<2;i++) request(buyer,body(post("/api/community/wants"),
                Map.of("category","LIFE","keyword","台灯","budget",25)),200);
        for (String price : List.of("26","25","24")) {
            item = catalog.save(sellerId,item.id,new Form("台灯","自用",Category.LIFE,Quality.GOOD,
                    "楼下","0",new BigDecimal(price),2,item.version,null));
        }
        assertEquals(1,unread());
        catalog.status(sellerId,item.id,false,false);
        catalog.status(sellerId,item.id,false,true);
        catalog.status(sellerId,item.id,false,true);
        assertEquals(2,unread());
        assertEquals(item.id.longValue(),request(buyer,get("/api/notices"),200).at("/rows/0/itemId").asLong());
    }

    @Test void bundleChatHasItsOwnRoomAndAllCategoriesCount() throws Exception {
        var book = catalog.save(sellerId,null,new Form("教材","自用",Category.BOOKS,Quality.GOOD,
                "楼下","0",new BigDecimal("15"),2,null,null));
        long id = purchase(create(book),"bundle_room");
        var room = request(buyer,post("/api/chats/orders/"+id),200);
        assertEquals(id,room.get("contextOrder").asLong());
        assertNotEquals(room.get("id"),request(buyer,post("/api/chats?itemId="+item.id),200).get("id"));
        assertEquals(room.get("id"),request(seller,post("/api/chats/orders/"+id),200).get("id"));
        assertEquals(2,request(seller,get("/api/orders/"+id),200).at("/order/bundleLines").size());
        request(other,get("/api/orders/"+id),403);
        request(seller,post("/api/orders/"+id+"/ACCEPT"),200);
        request(buyer,post("/api/orders/"+id+"/COMPLETE"),200);
        var extra = catalog.save(sellerId,null,new Form("耳机","自用",Category.DIGITAL,Quality.GOOD,
                "楼下","0",BigDecimal.TEN,1,null,null));
        var list = request(buyer,get("/api/me/recommendations"),200).findValuesAsText("id");
        assertTrue(list.contains(book.id.toString()));
        assertTrue(!list.contains(extra.id.toString()) || list.indexOf(book.id.toString()) < list.indexOf(extra.id.toString()));
    }

    @Test void overdueRemindsOnlyOnceAndExtensionNeedsTheOtherParty() throws Exception {
        String path = accept();
        jdbc.update("UPDATE handover SET deadline=1 WHERE order_id=?",Long.valueOf(path.substring(12)));
        handover.remind();
        handover.remind();
        assertEquals(3,unread());
        request(other,get("/api/admin/overdue"),403);
        assertEquals(1,request(admin,get("/api/admin/overdue"),200).size());
        request(buyer,body(patch(path+"/extension"),Map.of("action","REQUEST","revision",0)),200);
        var approve = Map.of("action","APPROVE","revision",1);
        request(buyer,body(patch(path+"/extension"),approve),403);
        request(seller,body(patch(path+"/extension"),approve),200);
        request(seller,body(patch(path+"/extension"),approve),409);
        assertEquals(0,request(admin,get("/api/admin/overdue"),200).size());
        assertEquals(5,request(buyer,get(path),200).get("events").size());
    }

    @Test void pickupIsBoundToOrderAndMustBeVerifiedOnce() throws Exception {
        String path = accept();
        String pickup = path+"/pickup";
        request(seller,post(pickup),403);
        var digits = request(buyer,post(pickup),200).get("digits").asText();
        assertEquals(8,digits.length());
        assertFalse(request(seller,get(path),200).toString().contains(digits));
        request(buyer,post(path+"/COMPLETE"),409);
        var code = Map.of("digits",digits);
        request(buyer,body(put(pickup),code),403);
        request(other,body(put(pickup),code),403);
        assertEquals(List.of(200,409),race(() -> statusOf(seller,body(put(pickup),code)),
                () -> statusOf(seller,body(put(pickup),code))));
        request(buyer,post(path+"/CANCEL"),409);
        request(buyer,post(path+"/COMPLETE"),200);
        request(seller,body(put(pickup),code),409);
        assertEquals("COMPLETED",request(buyer,get(path),200).at("/order/status").asText());
    }

    @Test void wrongAttemptsAndExpiredCodes() throws Exception {
        String path = accept();
        String pickup = path+"/pickup";
        var digits = request(buyer,post(pickup),200).get("digits").asText();
        var wrong = Map.of("digits",digits.equals("00000000") ? "11111111" : "00000000");
        for (int i=0;i<5;i++) assertFalse(request(seller,body(put(pickup),wrong),200).asBoolean());
        request(seller,body(put(pickup),Map.of("digits",digits)),409);
        request(buyer,post(pickup),200);
        jdbc.update("UPDATE handover SET validity=1 WHERE order_id=?",Long.valueOf(path.substring(12)));
        request(seller,body(put(pickup),wrong),409);
    }

    @Test void firstInFirstOutAndSellerProfile() throws Exception {
        request(buyer,put("/api/community/follows/"+sellerId),200);
        assertEquals(1,request(buyer,get("/api/community/sellers/"+sellerId),200).get("followers").asInt());
        String wait = "/api/waiting/"+item.id;
        request(other,put(wait+"?join=true"),409);
        long one = place(1);
        long two = place(1);
        assertEquals(0,request(buyer,get("/api/showcase?seller="+sellerId),200).get("total").asInt());
        request(seller,put(wait+"?join=true"),409);
        for (int i=0;i<2;i++) assertEquals(1,request(other,put(wait+"?join=true"),200).asInt());
        assertEquals(2,request(buyer,put(wait+"?join=true"),200).asInt());
        request(seller,post("/api/orders/"+one+"/CANCEL"),200);
        assertEquals(0,request(other,get(wait),200).asInt());
        assertEquals(1,request(buyer,get(wait),200).asInt());
        request(seller,post("/api/orders/"+two+"/CANCEL"),200);
        assertEquals(0,request(buyer,get(wait),200).asInt());
        assertEquals(1,request(buyer,get("/api/showcase?seller="+sellerId),200).get("total").asInt());
    }

    private String bid() throws Exception {
        return "/api/bids/"+request(buyer,body(post("/api/bids"),Map.of("itemId",item.id,"amount",18)),200).get("id");
    }

    @Test void counterAgreementAndSingleSpend() throws Exception {
        String path = bid();
        var accept = Map.of("action","ACCEPT","revision",0);
        request(buyer,body(patch(path),accept),403);
        request(other,body(patch(path),accept),403);
        request(seller,body(patch(path),Map.of("action","COUNTER","revision",0,"amount",20)),200);
        var agreed = request(buyer,body(patch(path),Map.of("action","ACCEPT","revision",1)),200);
        var checkout = new HashMap<String,Object>(Map.of("itemId",item.id,"quantity",1,"expectedPrice",item.price,
                "requestId","bid_order01","bidId",agreed.get("id").asLong()));
        request(other,body(post("/api/orders"),checkout),403);
        var result = request(buyer,body(post("/api/orders"),checkout),200);
        assertEquals(20,result.get("total").asInt());
        assertEquals(result,request(buyer,body(post("/api/orders"),checkout),200));
        checkout.put("requestId","bid_order02");
        request(buyer,body(post("/api/orders"),checkout),409);
        assertEquals(1,items.selectById(item.id).stock);
        assertEquals("USED",request(buyer,get("/api/bids"),200).at("/rows/0/state").asText());
    }

    @Test void changedPriceCannotConsumeAnAgreement() throws Exception {
        String path = bid();
        request(seller,body(patch(path),Map.of("action","ACCEPT","revision",0)),200);
        catalog.save(sellerId,item.id,new Form("台灯","自用",Category.LIFE,Quality.GOOD,
                "楼下","0",new BigDecimal("28"),2,item.version,null));
        assertEquals("STALE",request(buyer,get("/api/bids"),200).at("/rows/0/state").asText());
        request(buyer,body(post("/api/orders"),Map.of("quantity",1,"itemId",item.id,"expectedPrice",28,
                "bidId",Long.valueOf(path.substring(10)),"requestId","changed_price")),409);
        assertEquals(2,items.selectById(item.id).stock);
    }

    @Test void expiredCannotAccept() throws Exception {
        String path = bid();
        jdbc.update("UPDATE trade_bid SET expires=1 WHERE item_id=?",item.id);
        request(seller,body(patch(path),Map.of("action","ACCEPT","revision",0)),409);
        assertEquals("EXPIRED",request(buyer,get("/api/bids"),200).at("/rows/0/state").asText());
    }
}
