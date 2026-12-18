package cn.campustrade.mapper;

import org.apache.ibatis.annotations.*;
import java.util.List;

public interface ChatMapper {
    record Room(long id, long itemId, long buyerId, long sellerId) {}
    record Summary(long id, long itemId, String title, String cover, String peer,
                   String preview, Long sentAt, long unread, long contextOrder) {}
    record Message(long id, long senderId, String body, long createdAt, boolean seen) {}

    @Select("SELECT id,item_id,buyer_id,seller_id FROM chat_room WHERE item_id=#{item} AND buyer_id=#{buyer} AND context_order=#{context}")
    Room find(long item, long buyer, long context);

    @Insert("INSERT INTO chat_room(item_id,buyer_id,seller_id,context_order) VALUES(#{item},#{buyer},#{seller},#{context})")
    void open(long item, long buyer, long seller, long context);

    @Select("SELECT id,item_id,buyer_id,seller_id FROM chat_room WHERE id=#{id} FOR UPDATE")
    Room lock(long id);

    String MINE = "(r.buyer_id=#{user} OR r.seller_id=#{user})";
    String SUMMARY = """
        SELECT r.id,r.item_id,COALESCE(o.title,i.title) AS title,COALESCE(o.cover,i.cover) AS cover,a.nickname AS peer,m.body AS preview,m.created_at AS sent_at,
               (SELECT COUNT(*) FROM chat_message c WHERE c.recipient_id=#{user} AND c.seen=FALSE
                 AND c.room_id=r.id) AS unread,r.context_order
        FROM chat_room r JOIN item i ON i.id=r.item_id
        LEFT JOIN trade_order o ON o.id=r.context_order
        JOIN account a ON a.id=CASE WHEN r.buyer_id=#{user} THEN r.seller_id ELSE r.buyer_id END
        LEFT JOIN chat_message m ON m.id=r.last_id
        WHERE """ + " " + MINE;

    @Select("SELECT COUNT(*) FROM chat_room r WHERE " + MINE + " AND r.last_id IS NOT NULL")
    long count(long user);

    @Select(SUMMARY + " AND r.last_id IS NOT NULL ORDER BY r.last_id DESC LIMIT #{size} OFFSET #{offset}")
    List<Summary> list(long user, int size, int offset);

    @Select(SUMMARY + " AND r.id=#{room}")
    Summary summary(long user, long room);

    @Select("SELECT COUNT(*) FROM chat_message WHERE recipient_id=#{user} AND seen=FALSE")
    long unread(long user);

    @Select("""
        SELECT id,sender_id,body,created_at,seen FROM chat_message
        WHERE room_id=#{room} AND id<#{before} ORDER BY id DESC LIMIT 31
        """)
    List<Message> history(long room, long before);

    @Select("""
        SELECT id,sender_id,body,created_at,seen FROM chat_message
        WHERE room_id=#{room} AND sender_id=#{sender} AND request_id=#{key}
        """)
    Message prior(long room, long sender, String key);

    @Insert("""
        INSERT INTO chat_message(room_id,sender_id,recipient_id,request_id,body,created_at)
        VALUES (#{room},#{sender},#{recipient},#{key},#{body},#{now})
        """)
    void send(long room, long sender, long recipient, String key, String body, long now);

    @Update("UPDATE chat_room SET last_id=#{message} WHERE id=#{room}")
    void touch(long room, long message);

    @Update("""
        UPDATE chat_message SET seen=TRUE WHERE room_id=#{room} AND recipient_id=#{user}
        AND seen=FALSE AND id<=#{through}
        """)
    int read(long room, long user, long through);
}
