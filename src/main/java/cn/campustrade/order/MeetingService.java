package cn.campustrade.order;

import cn.campustrade.common.Problem;
import cn.campustrade.mapper.*;
import cn.campustrade.model.*;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class MeetingService {
    public record Proposal(@NotNull Long meetAt, @NotBlank @Size(max=48) String place,
                           @NotNull @Min(0) Integer version) {}
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.of("Asia/Shanghai"));
    private final TradeOrderMapper orders;
    private final MeetingMapper meetings;
    private final NoticeMapper notices;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    public MeetingService(TradeOrderMapper orders, MeetingMapper meetings, NoticeMapper notices,
                          org.springframework.jdbc.core.JdbcTemplate db) {
        this.db = db;
        this.orders = orders;
        this.meetings = meetings;
        this.notices = notices;
    }

    // 仅为本人订单列表补齐仍生效的约定，避免每张订单单独查一次数据库。
    public void attach(List<TradeOrder> rows) {
        var accepted = rows.stream().filter(o -> "ACCEPTED".equals(o.status))
                .collect(Collectors.toMap(o -> o.id, Function.identity()));
        if (!accepted.isEmpty()) {
            meetings.selectByIds(accepted.keySet()).forEach(m -> accepted.get(m.orderId).meeting = m);
        }
    }

    // 锁的顺序固定为先订单后预约，与取消/收货操作在同一张订单上串行。
    private TradeOrder participant(long user, long id) {
        var order = orders.lock(id);
        if (order == null) throw Problem.missing();
        if (user != order.buyerId && user != order.sellerId) throw Problem.denied();
        if (!"ACCEPTED".equals(order.status)) throw Problem.conflict("只有待面交订单可以预约");
        return order;
    }

    @Transactional
    public Meeting propose(long user, long id, Proposal proposal) {
        var order = participant(user, id);
        long now = System.currentTimeMillis();
        if (proposal.meetAt <= now || proposal.meetAt > now + Duration.ofDays(30).toMillis()) {
            throw Problem.bad("请预约未来 30 天内的时间");
        }
        var current = meetings.selectById(id);
        int version = current == null ? 0 : current.version;
        if (proposal.version != version) throw stale();
        var next = new Meeting();
        next.orderId = id;
        next.proposedBy = user;
        next.meetAt = proposal.meetAt;
        next.place = proposal.place.strip();
        next.confirmed = false;
        next.version = version + 1;
        if (current == null) meetings.insert(next);
        else meetings.updateById(next);
        notifyPeer(order, user, next, current == null ? "发起面交预约，请确认" : "提出改约，请重新确认");
        return next;
    }

    @Transactional
    public Meeting confirm(long user, long id, int version) {
        var order = participant(user, id);
        var meeting = meetings.selectById(id);
        if (meeting == null || version != meeting.version || meeting.confirmed) throw stale();
        if (meeting.proposedBy == user) throw Problem.denied();
        if (meeting.meetAt <= System.currentTimeMillis()) throw Problem.conflict("预约时间已过，请改约");
        meeting.confirmed = true;
        meeting.version++;
        meetings.updateById(meeting);
        long minimum = meeting.meetAt + Duration.ofDays(1).toMillis();
        db.update("UPDATE handover SET deadline=?,reminded=FALSE WHERE order_id=? AND deadline<?",minimum,id,minimum);
        notifyPeer(order, user, meeting, "已确认面交");
        return meeting;
    }

    private Problem stale() {
        return Problem.conflict("预约已变化，请刷新订单后核对");
    }

    private void notifyPeer(TradeOrder order, long user, Meeting meeting, String event) {
        var note = new Notice();
        note.orderId = order.id;
        note.userId = user == order.buyerId ? order.sellerId : order.buyerId;
        note.body = "订单 #" + order.id + " · 对方" + event + " · "
                + TIME.format(Instant.ofEpochMilli(meeting.meetAt)) + "（北京时间） · " + meeting.place;
        note.seen = false;
        note.createdAt = System.currentTimeMillis();
        notices.insert(note);
    }
}
