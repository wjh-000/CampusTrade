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
        "spring.datasource.url=jdbc:h2:mem:phase_one;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.profiles.active=local", "trade.scan-ms=600000", "logging.level.root=WARN"})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PhaseOneIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CatalogService catalog;
    @Autowired OrderService orders;
    @Autowired JdbcTemplate jdbc;
    @Autowired ItemMapper items;

    String buyer, seller, other;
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

    @BeforeAll void accounts() throws Exception {
        var b = login("buyer");
        var s = login("seller");
        buyerId = b.at("/user/id").asLong();
        sellerId = s.at("/user/id").asLong();
        buyer = "Bearer " + b.path("token").asText();
        seller = "Bearer " + s.path("token").asText();
        other = "Bearer " + login("admin").path("token").asText();
    }

    private Form form(String price, Integer version, List<String> gallery) {
        return new Form("实拍教材", "无缺页", Category.BOOKS, Quality.GOOD, "书店",
                "0", new BigDecimal(price), 1, version, gallery);
    }

    @BeforeEach void publish() {
        item = catalog.save(sellerId, null, form("29.90", null, null));
    }

    private int drops() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notice WHERE user_id=? AND body LIKE ?",
                Integer.class, buyerId, "收藏降价%（#" + item.id + "）%");
    }

    @Test void favoritesArePrivateAndPriceDropsAreTransactional() throws Exception {
        String path = "/api/favorites/" + item.id;
        request(null, put(path), 401);
        request(seller, put(path), 400);
        request(buyer, put(path), 200);
        request(buyer, put(path), 200);
        assertTrue(request(buyer, get(path), 200).asBoolean());
        assertFalse(request(other, get(path), 200).asBoolean());
        var list = request(buyer, get("/api/favorites"), 200);
        assertEquals(item.id.longValue(), list.at("/rows/0/id").asLong());
        assertEquals(1, items.selectById(item.id).stock);
        catalog.save(sellerId, item.id, form("29.9", 0, null));
        catalog.save(sellerId, item.id, form("40.00", 1, null));
        assertEquals(0, drops());
        catalog.save(sellerId, item.id, form("18.20", 2, null));
        assertEquals(1, drops());
        request(buyer, delete(path), 200);
        request(buyer, delete(path), 200);
        catalog.save(sellerId, item.id, form("17", 3, null));
        assertEquals(1, drops());
    }

    @Test void hiddenGoodsCanStillBeRemovedWithoutExposingTheirContents() throws Exception {
        String path = "/api/favorites/" + item.id;
        request(buyer, put(path), 200);
        catalog.status(sellerId, item.id, false, false);
        catalog.save(sellerId, item.id, form("12", 1, null));
        assertEquals(0, drops());
        request(other, put(path), 404);
        var row = request(buyer, get("/api/favorites"), 200).at("/rows/0");
        assertEquals("商品暂不可用", row.path("title").asText());
        assertTrue(row.path("price").isNull());
        request(buyer, delete(path), 200);
    }

    private String open() throws Exception {
        var r = request(buyer, post("/api/chats?itemId=" + item.id), 200);
        return "/api/chats/" + r.get("id").asLong();
    }

    private JsonNode send(String path, String auth, String text, String key, int expected) throws Exception {
        return request(auth, body(post(path), Map.of("body", text, "requestId", key)), expected);
    }

    @Test void onlyMembersCanSeeSendAndMarkTheirMessages() throws Exception {
        request(seller, post("/api/chats?itemId=" + item.id), 400);
        String path = open();
        assertEquals(path, open());
        request(null, get(path), 401);
        request(other, get(path), 404);
        send(path, other, "冒充", "bad-peer", 404);
        request(other, patch(path + "/read?through=99"), 404);
        send(path, buyer, " ", "bad-blank", 400);
        send(path, buyer, "a".repeat(501), "too-long", 400);
        var first = send(path, buyer, "请问有笔记吗", "retry-0001", 200);
        assertEquals(first, send(path, buyer, "请问有笔记吗", "retry-0001", 200));
        send(path, buyer, "换个问题", "retry-0001", 409);
        send(path, buyer, "可以面交吗", "retry-0002", 200);
        assertEquals(2, request(seller, get(path), 200).at("/room/unread").asInt());
        String mark = path + "/read?through=" + first.get("id").asLong();
        assertEquals(0, request(buyer, patch(mark), 200).asInt());
        assertEquals(1, request(seller, patch(mark), 200).asInt());
        var result = request(seller, get(path), 200);
        assertEquals(1, result.at("/room/unread").asInt());
        assertTrue(result.at("/messages/0/seen").asBoolean());
        assertFalse(result.at("/messages/1/seen").asBoolean());
        send(path, seller, "没问题", "retry-0001", 200);
        assertEquals("没问题", request(buyer, get("/api/chats"), 200).at("/rows/0/preview").asText());
        assertTrue(request(buyer, get("/api/chats/unread"), 200).asLong() >= 1);
    }

    @Test void historyCursorDoesNotRepeatMessages() throws Exception {
        String path = open();
        for (int i=1; i<=31; i++) send(path, buyer, "第" + i + "条", "message-" + i, 200);
        var latest = request(seller, get(path), 200);
        assertEquals(30, latest.path("messages").size());
        assertTrue(latest.get("hasMore").asBoolean());
        var older = request(seller, get(path + "?before=" + latest.at("/messages/0/id").asLong()), 200);
        assertEquals(1, older.path("messages").size());
        assertEquals("第1条", older.at("/messages/0/body").asText());
        assertFalse(older.get("hasMore").asBoolean());
    }

    private String order(boolean accept) throws Exception {
        var order = orders.place(buyerId, new OrderService.Checkout(
                item.id, 1, item.price, UUID.randomUUID().toString()));
        String path = "/api/orders/" + order.id;
        if (accept) request(seller, post(path + "/ACCEPT"), 200);
        return path;
    }

    private JsonNode propose(String path, String auth, int version, String place, long at, int expected)
            throws Exception {
        return request(auth, body(put(path + "/meeting"), Map.of(
                "version", version, "place", place, "meetAt", at)), expected);
    }

    @Test void orderCanOpenChatWhenLastUnitWasReserved() throws Exception {
        String order = order(false);
        String path = "/api/chats" + order.substring("/api".length());
        assertEquals(0, items.selectById(item.id).stock);
        request(other, post(path), 404);
        var id = request(seller, post(path), 200).path("id").asLong();
        assertEquals(id, request(buyer, post(path), 200).path("id").asLong());
        assertEquals("/api/chats/" + id, open());
        request(buyer, post(order + "/CANCEL"), 200);
        request(seller, post(path), 409);
    }

    @Test void meetingRequiresTwoParticipantsAndFreshVersion() throws Exception {
        String path = order(false);
        long at = System.currentTimeMillis() + 7200000;
        propose(path, buyer, 0, "北门", at, 409);
        request(seller, post(path + "/ACCEPT"), 200);
        propose(path, other, 0, "北门", at, 403);
        propose(path, buyer, 0, " ", at, 400);
        propose(path, buyer, 0, "北门", 1, 400);
        propose(path, buyer, 0, "北门", at + TimeUnit.DAYS.toMillis(30), 400);
        assertEquals(1, propose(path, buyer, 0, "北门", at, 200).path("version").asInt());
        request(buyer, patch(path + "/meeting?version=1"), 403);
        request(other, patch(path + "/meeting?version=1"), 403);
        request(seller, patch(path + "/meeting?version=1"), 200);
        var next = propose(path, seller, 2, "图书馆", at + 1000, 200);
        assertFalse(next.path("confirmed").asBoolean());
        request(buyer, patch(path + "/meeting?version=1"), 409);
        assertTrue(request(buyer, get("/api/notices"), 200).at("/rows/0/body").asText().contains("改约"));
        request(buyer, patch(path + "/meeting?version=3"), 200);
        request(buyer, patch(path + "/meeting?version=3"), 409);
        var active = request(buyer, get("/api/orders"), 200).at("/rows/0");
        assertEquals("ACCEPTED", active.path("status").asText());
        assertEquals("图书馆", active.at("/meeting/place").asText());
        assertTrue(active.at("/meeting/confirmed").asBoolean());
        assertEquals("书店", active.path("location").asText());
        request(buyer, post(path + "/COMPLETE"), 200);
        propose(path, buyer, 4, "食堂", at, 409);
        assertFalse(request(buyer, get("/api/orders"), 200).at("/rows/0").has("meeting"));
    }

    @Test void concurrentProposalsDoNotOverwriteAndCancellationStopsConfirmation() throws Exception {
        String path = order(true);
        var pool = Executors.newFixedThreadPool(2);
        var gate = new CyclicBarrier(2);
        try {
            Callable<Integer> attempt = () -> {
                var cmd = body(put(path + "/meeting"), Map.of("version", 0, "place", "东门",
                        "meetAt", System.currentTimeMillis() + 3600000));
                gate.await(5, TimeUnit.SECONDS);
                return mvc.perform(cmd.header("Authorization", buyer)).andReturn().getResponse().getStatus();
            };
            var a = pool.submit(attempt);
            var b = pool.submit(attempt);
            assertEquals(Set.of(200, 409), Set.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)));
        } finally {
            pool.shutdownNow();
        }
        request(buyer, post(path + "/CANCEL"), 200);
        request(seller, patch(path + "/meeting?version=1"), 409);
        assertEquals(1, items.selectById(item.id).stock);
    }

    private String upload(String auth) throws Exception {
        var output = new ByteArrayOutputStream();
        var image = new BufferedImage(2400, 600, BufferedImage.TYPE_INT_ARGB);
        ImageIO.write(image, "png", output);
        var file = new MockMultipartFile("file", "example.png", "image/png", output.toByteArray());
        return request(auth, multipart("/api/photos").file(file), 200).asText();
    }

    @Test void galleryUsesOwnedCompressedPicturesAndPreservesOrderAcrossLegacyEdits() throws Exception {
        String photo = upload(seller);
        var bytes = mvc.perform(get("/api/photos/" + photo)).andReturn().getResponse().getContentAsByteArray();
        var image = ImageIO.read(new ByteArrayInputStream(bytes));
        assertEquals(1600, image.getWidth());
        assertEquals(400, image.getHeight());
        assertTrue(image.getColorModel().hasAlpha());
        String path = "/api/items/" + item.id;
        var images = List.of("1", photo, "4", "3", "2");
        request(null, get(path), 200);
        request(seller, body(put(path), form("18", 0, images)), 200);
        assertEquals(json.valueToTree(images), request(null, get(path), 200).path("gallery"));
        assertEquals(json.valueToTree(images), request(seller, get("/api/me/items"), 200).at("/rows/0/gallery"));
        catalog.save(sellerId, item.id, form("18", 1, null));
        assertEquals(json.valueToTree(images), request(null, get(path), 200).path("gallery"));
        catalog.save(sellerId, item.id, form("18", 2, List.of()));
        assertFalse(request(null, get(path), 200).has("gallery"));
    }

    @Test void invalidGalleryDoesNotChangeItemOrSendNotice() throws Exception {
        request(buyer, put("/api/favorites/" + item.id), 200);
        String path = "/api/items/" + item.id;
        for (var invalid : List.of(List.of("0"), List.of("3", "3"), List.of("bad"),
                List.of("1","2","3","4","5","6"), List.of(upload(buyer)))) {
            request(seller, body(put(path), form("12", 0, invalid)), 400);
        }
        assertEquals(0, items.selectById(item.id).version);
        assertEquals(0, drops());
        request(buyer, delete("/api/favorites/" + item.id), 200);
    }
}
