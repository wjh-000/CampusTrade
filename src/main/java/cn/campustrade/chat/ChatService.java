package cn.campustrade.chat;

import cn.campustrade.common.*;
import cn.campustrade.mapper.*;
import cn.campustrade.mapper.ChatMapper.*;
import jakarta.validation.constraints.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class ChatService {
    public record Draft(@NotBlank @Size(max=500) String body,
                        @NotNull @Pattern(regexp="[a-zA-Z0-9_-]{8,64}") String requestId) {}
    public record History(Summary room, List<Message> messages, boolean hasMore) {}
    public record Changed(long buyer, long seller) {}

    private final BundleMapper bundles;
    private final ChatMapper chats;
    private final ItemMapper items;
    private final AccountMapper accounts;
    private final TradeOrderMapper orders;
    private final ApplicationEventPublisher events;

    public ChatService(ChatMapper chats, ItemMapper items, AccountMapper accounts,
                       TradeOrderMapper orders, ApplicationEventPublisher events, BundleMapper bundles) {
        this.bundles = bundles;
        this.orders = orders;
        this.chats = chats;
        this.items = items;
        this.accounts = accounts;
        this.events = events;
    }

    @Transactional
    public Summary open(long user, long itemId) {
        var item = items.lock(itemId);
        if (item == null || !"ACTIVE".equals(item.status)) throw Problem.missing();
        if (item.sellerId == user) throw Problem.bad("不能给自己发私信");
        if (!accounts.selectById(item.sellerId).enabled) throw Problem.conflict("卖家已停用");
        return getOrCreate(user, itemId, user, item.sellerId, 0);
    }

    @Transactional
    public Summary fromOrder(long user, long id) {
        var order = orders.lock(id);
        if (order == null || (user != order.buyerId && user != order.sellerId)) throw Problem.missing();
        if (!"PENDING".equals(order.status) && !"ACCEPTED".equals(order.status)) {
            throw Problem.conflict("请从进行中的订单联系对方");
        }
        var item = items.lock(order.itemId);
        if ("BLOCKED".equals(item.status)) throw Problem.conflict("商品已封禁");
        return getOrCreate(user, order.itemId, order.buyerId, order.sellerId, bundles.purchased(id) == null ? 0 : id);
    }

    // 两个入口都先锁商品。卖家从订单发起时也使用原买家编号，避免把同一段对话拆成两份。
    private Summary getOrCreate(long user, long itemId, long buyer, long seller, long context) {
        var room = chats.find(itemId, buyer, context);
        if (room == null) {
            chats.open(itemId, buyer, seller, context);
            room = chats.find(itemId, buyer, context);
        }
        return chats.summary(user, room.id());
    }

    @Transactional(readOnly = true)
    public History history(long user, long id, long before) {
        // 先检查会话归属，再取正文。未参与会话的用户无法推测会话是否存在。
        var summary = chats.summary(user, id);
        if (summary == null) throw Problem.missing();
        var messages = new ArrayList<>(chats.history(id, before));
        boolean more = messages.size() > 30;
        if (more) messages.remove(30);
        Collections.reverse(messages);
        return new History(summary, messages, more);
    }

    private Room member(long user, long id) {
        var room = chats.lock(id);
        if (room == null || (user != room.buyerId() && user != room.sellerId())) throw Problem.missing();
        return room;
    }

    @Transactional
    public Message send(long user, long id, Draft draft) {
        var room = member(user, id);
        String body = draft.body.strip();
        var previous = chats.prior(id, user, draft.requestId);
        if (previous != null) {
            if (!previous.body().equals(body)) throw Problem.conflict("本次发送的内容已改变");
            return previous;
        }
        // 接收者由会话推导，客户端不能指定。库存售罄后仍可协商面交。
        long peer = user == room.buyerId() ? room.sellerId() : room.buyerId();
        if (!accounts.selectById(peer).enabled) throw Problem.conflict("对方账号已停用");
        if ("BLOCKED".equals(items.selectById(room.itemId()).status)) throw Problem.conflict("商品已封禁");
        chats.send(id, user, peer, draft.requestId, body, System.currentTimeMillis());
        var sent = chats.prior(id, user, draft.requestId);
        chats.touch(id, sent.id());
        events.publishEvent(new Changed(room.buyerId(), room.sellerId()));
        return sent;
    }

    @Transactional
    public int read(long user, long id, long through) {
        var room = member(user, id);
        // 只标到页面看到的最后一条，保留同时到达的新消息。
        int count = chats.read(id, user, through);
        if (count > 0) events.publishEvent(new Changed(room.buyerId(), room.sellerId()));
        return count;
    }
}
