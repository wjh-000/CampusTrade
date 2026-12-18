package cn.campustrade.common;

import cn.campustrade.mapper.NoticeMapper;
import cn.campustrade.model.Notice;
import org.springframework.stereotype.Component;

/** 与调用方共享事务，业务回滚时也撤销提醒。 */
@Component
public class TradeNotices {
    private final NoticeMapper notices;

    public TradeNotices(NoticeMapper notices) { this.notices = notices; }

    public void send(long recipient, Long orderId, String text) {
        write(recipient, orderId, null, text);
    }

    public void item(long recipient, long itemId, String text) {
        write(recipient, null, itemId, text);
    }

    private void write(long recipient, Long orderId, Long itemId, String text) {
        var note = new Notice();
        note.itemId = itemId;
        note.userId = recipient;
        note.orderId = orderId;
        note.body = orderId == null ? text : "订单 #" + orderId + " · " + text;
        note.seen = false;
        note.createdAt = System.currentTimeMillis();
        notices.insert(note);
    }
}
