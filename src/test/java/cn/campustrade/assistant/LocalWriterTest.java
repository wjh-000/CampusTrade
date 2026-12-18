package cn.campustrade.assistant;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

/** 仅测试协议、错误处理与数据最小化，无需下载模型或依赖一台已安装 Ollama 的电脑。 */
class LocalWriterTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicReference<JsonNode> request = new AtomicReference<>();
    private final AtomicReference<String> output = new AtomicReference<>();
    private HttpServer server;
    private LocalWriter writer;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/generate", exchange -> {
            try (exchange) {
                request.set(json.readTree(exchange.getRequestBody()));
                String reply = output.get();
                byte[] bytes = (reply == null ? "unavailable" : reply).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(reply == null ? 503 : 200,bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        writer = new LocalWriter("example",json,server.getAddress().getPort());
    }

    @AfterEach void stop() { server.stop(0); }

    @Test void sendsOnlyTheDraftAndUsesNonStreamingText() {
        output.set("{\"response\":\"自用教材，有笔记。\"}");
        assertEquals("自用教材，有笔记。",writer.polish("教材，有笔记").orElseThrow());
        assertEquals("教材，有笔记",request.get().get("prompt").asText());
        assertFalse(request.get().get("stream").asBoolean());
        assertEquals("example",request.get().get("model").asText());
        assertEquals(5,request.get().size());
    }

    @Test void fallsBackOnErrorsAndReleasesSlot() {
        assertTrue(writer.polish("草稿").isEmpty());
        output.set("invalid json");
        assertTrue(writer.polish("草稿").isEmpty());
        output.set("{\"response\":7}");
        assertTrue(writer.polish("草稿").isEmpty());
        output.set("{\"response\":\"正常\"}");
        assertEquals("正常",writer.polish("草稿").orElseThrow());
    }

    @Test void defaultNeverCallsInference() {
        var disabled = new LocalWriter("",json,server.getAddress().getPort());
        assertTrue(disabled.polish("草稿").isEmpty());
        assertNull(request.get());
    }
}
