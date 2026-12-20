package cn.campustrade.auth;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/** 入口与登录接口同源。只有已发布版本的 Vue 程序、样式和内置图片由独立 CDN 提供。 */
@RestController
@ConditionalOnProperty(name = "trade.invited", havingValue = "true")
public class ShareEntry {
    private final String local;
    private final String accelerated;

    public ShareEntry() throws IOException {
        local = new ClassPathResource("static/index.html").getContentAsString(StandardCharsets.UTF_8);
        var manifest = new Properties();
        try (var input = new ClassPathResource("web-cdn.properties").getInputStream()) {
            manifest.load(input);
        }
        accelerated = rewrite(local, manifest.getProperty("revision", ""), manifest.getProperty("entry", ""));
    }

    static String rewrite(String html, String revision, String entry) {
        // 新构建没有发布、文件名不匹配时保留完整本机版本。请求参数不能指定脚本域名。
        if (!revision.matches("[0-9a-f]{40}") || !entry.matches("index-[A-Za-z0-9_-]{8}\\.js")
                || !html.contains("src=\"./assets/" + entry + "\"")) return html;
        String url = "https://cdn.jsdelivr.net/gh/wjh-000/CampusTrade@" + revision + "/assets/";
        return html.replace("src=\"./assets/", "src=\"" + url)
                   .replace("href=\"./assets/", "href=\"" + url);
    }

    @GetMapping(value = "/", produces = MediaType.TEXT_HTML_VALUE)
    public String index(@RequestParam(defaultValue = "false") boolean cdn,
                        @RequestParam(defaultValue = "false") boolean local) {
        return cdn && !local ? accelerated : this.local;
    }
}
