package cn.campustrade.ops;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;

/** Docker 单独运行这个类。只使用 JRE，自身不加载 Spring，也无需镜像额外安装 curl。 */
public final class ReadinessProbe {
    private ReadinessProbe() {}

    public static void main(String[] args) {
        int port = Integer.parseInt(args[0]);
        try {
            int status = request(port);
            if (status == HttpURLConnection.HTTP_NO_CONTENT) return;
            System.err.println("GET /readyz HTTP " + status);
        } catch (IOException e) {
            System.err.println("GET /readyz " + e.getClass().getSimpleName());
        }
        System.exit(1);
    }

    private static int request(int port) throws IOException {
        var url = URI.create("http://127.0.0.1:" + port + "/readyz").toURL();
        var connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setConnectTimeout(1000);
            connection.setReadTimeout(2000);
            // 登录页跳转或普通首页的 200 都不能替代就绪信号。
            connection.setInstanceFollowRedirects(false);
            return connection.getResponseCode();
        } finally {
            connection.disconnect();
        }
    }
}
