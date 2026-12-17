package cn.campustrade.chat;

import cn.campustrade.mapper.AccountMapper;
import jakarta.servlet.*;
import jakarta.websocket.*;
import jakarta.websocket.server.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 使用内嵌 Tomcat 的 Jakarta WebSocket。只发刷新信号，私信内容始终经已鉴权的 HTTP 接口读取。
 * 每个标签页单独登记，断线后由客户端重新读取数据库。
 */
@Component
public class ChatSocket implements ServletContextInitializer {
    private record Identity(long user, int version, Instant expires) {}
    private final ConcurrentHashMap<Session, Identity> online = new ConcurrentHashMap<>();
    private final ObjectProvider<JwtDecoder> decoder;
    private final ObjectProvider<AccountMapper> accounts;

    public ChatSocket(ObjectProvider<JwtDecoder> decoder, ObjectProvider<AccountMapper> accounts) {
        this.decoder = decoder;
        this.accounts = accounts;
    }

    @Override
    public void onStartup(ServletContext context) {
        context.addListener(new ServletContextListener() {
            @Override
            public void contextInitialized(ServletContextEvent event) {
                var server = (ServerContainer) context.getAttribute(ServerContainer.class.getName());
                var config = ServerEndpointConfig.Builder.create(Connection.class, "/ws/chat")
                        .configurator(new ServerEndpointConfig.Configurator() {
                            @Override public <T> T getEndpointInstance(Class<T> type) {
                                return type.cast(new Connection());
                            }
                        }).build();
                try {
                    server.addEndpoint(config);
                } catch (DeploymentException e) {
                    throw new IllegalStateException("私信连接注册失败", e);
                }
            }
        });
    }

    public class Connection extends Endpoint {
        @Override
        public void onOpen(Session socket, EndpointConfig config) {
            socket.setMaxTextMessageBufferSize(4096);
            socket.setMaxIdleTimeout(10_000);
            // 登录令牌只通过首帧发送，避免在 URL 或访问日志中留下令牌。
            socket.addMessageHandler(String.class, frame -> {
                var session = online.get(socket);
                if (session != null) {
                    if (!"ping".equals(frame) || !Instant.now().isBefore(session.expires)) close(socket);
                    return;
                }
                try {
                    var jwt = decoder.getObject().decode(frame);
                    var identity = new Identity(Long.parseLong(jwt.getSubject()),
                            ((Number) jwt.getClaim("ver")).intValue(), jwt.getExpiresAt());
                    if (!valid(identity)) {
                        close(socket);
                        return;
                    }
                    socket.setMaxIdleTimeout(90_000);
                    online.put(socket, identity);
                    socket.getAsyncRemote().sendText("ready");
                } catch (RuntimeException e) {
                    close(socket);
                }
            });
        }

        @Override public void onClose(Session socket, CloseReason reason) { online.remove(socket); }
        @Override public void onError(Session socket, Throwable error) { close(socket); }
    }

    private boolean valid(Identity identity) {
        if (!Instant.now().isBefore(identity.expires)) return false;
        var account = accounts.getObject().selectById(identity.user);
        return account != null && account.enabled && account.tokenVersion == identity.version;
    }

    @TransactionalEventListener
    public void afterCommit(ChatService.Changed event) {
        online.forEach((socket, identity) -> {
            if (identity.user != event.buyer() && identity.user != event.seller()) return;
            try {
                if (!socket.isOpen() || !valid(identity)) close(socket);
                else socket.getAsyncRemote().sendText("sync", result -> {
                    if (!result.isOK()) close(socket);
                });
            } catch (RuntimeException error) {
                close(socket);
            }
        });
    }

    private void close(Session socket) {
        online.remove(socket);
        try {
            socket.close();
        } catch (IOException | IllegalStateException ignored) {
            // 连接已经断开。
        }
    }
}
