package cn.campustrade.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** ES 只提供相关度排序。库存、价格、可见性和精确分页始终由数据库决定。 */
@Component
public class SearchIndex {
    private final String server;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofMillis(700)).build();
    private volatile long cursor;
    private long lastId;
    private long nextRefresh;

    public SearchIndex(@Value("${trade.search.url:}") String server,JdbcTemplate db,ObjectMapper json) {
        this.server=server;
        this.db=db;
        this.json=json;
    }

    private String post(String path,String body,int timeout) throws Exception {
        var request=HttpRequest.newBuilder(URI.create(server+path)).timeout(Duration.ofMillis(timeout))
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var result=http.send(request,HttpResponse.BodyHandlers.ofString());
        if (result.statusCode()/100!=2) throw new java.io.IOException("search "+result.statusCode());
        return result.body();
    }

    @Scheduled(fixedDelay=4000,initialDelay=2000)
    public void index() {
        if (server.isBlank()) return;
        try {
            // 定期从头对齐，修复提交顺序倒置或搜索卷重建造成的遗漏。
            if (System.currentTimeMillis()>=nextRefresh) {
                cursor=lastId=0;
                nextRefresh=Long.MAX_VALUE;
            }
            var rows=db.queryForList("""
                SELECT id,title,description,status,updated_at FROM item
                WHERE updated_at>? OR (updated_at=? AND id>?) ORDER BY updated_at,id LIMIT 200
                """,cursor,cursor,lastId);
            if (rows.isEmpty()) {
                if (nextRefresh==Long.MAX_VALUE) nextRefresh=System.currentTimeMillis()+3600000L;
                return;
            }
            var body=new StringBuilder();
            for (var row:rows) {
                body.append(json.writeValueAsString(Map.of("index",Map.of("_id",row.get("id").toString())))).append('\n');
                boolean active="ACTIVE".equals(row.get("status"));
                body.append(json.writeValueAsString(Map.of("title",active?row.get("title"):"",
                        "description",active?row.get("description"):""))).append('\n');
            }
            if (json.readTree(post("/campus-items/_bulk",body.toString(),4500)).path("errors").asBoolean(true))
                throw new java.io.IOException("bulk");
            var last=rows.get(rows.size()-1);
            cursor=((Number)last.get("updated_at")).longValue();
            lastId=((Number)last.get("id")).longValue();
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        catch (Exception ex) { org.slf4j.LoggerFactory.getLogger(getClass()).warn("搜索索引暂不可用，将重试"); }
    }

    List<Long> rank(String keyword) {
        if (server.isBlank() || keyword.isBlank()) return List.of();
        try {
            var match=Map.of("query",keyword,"fields",List.of("title^3","description"),"operator","and");
            var query=Map.of("size",100,"_source",false,"query",Map.of("multi_match",match));
            var result=json.readTree(post("/campus-items/_search",json.writeValueAsString(query),900));
            var ids=new ArrayList<Long>();
            for (var hit:result.path("hits").path("hits")) ids.add(Long.parseLong(hit.path("_id").asText()));
            return ids;
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        catch (Exception ignored) { /* 搜索服务离线时走本地检索 */ }
        return List.of();
    }
}
