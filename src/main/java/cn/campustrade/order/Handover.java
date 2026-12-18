package cn.campustrade.order;

import cn.campustrade.common.*;
import cn.campustrade.mapper.*;
import cn.campustrade.model.*;
import cn.campustrade.support.SupportService;
import org.springframework.jdbc.core.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.security.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

@Service
public class Handover {
    public record Progress(long deadline, Long applicant, int revision, Long validity, boolean verified) {}
    public record Event(long at, String text) {}
    public record Detail(TradeOrder order, Progress progress, List<Event> events) {}
    public record Code(String digits, long until) {}
    public record Late(long id, String title, long deadline, boolean verified) {}
    public enum Extension { REQUEST, APPROVE, DECLINE }

    private static final long DAY = Duration.ofDays(1).toMillis();
    private final long initialWindow;
    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate db;
    private final TradeOrderMapper orders;
    private final TradeNotices notices;
    private final GraduationService packs;
    private final SupportService support;
    private final MeetingService meetings;

    public Handover(JdbcTemplate db, TradeOrderMapper orders, TradeNotices notices, GraduationService packs,
                    SupportService support, MeetingService meetings,
                    @org.springframework.beans.factory.annotation.Value("${trade.handover-minutes:2880}") int minutes) {
        if (minutes < 1 || minutes > 43200) throw new IllegalArgumentException("面交期限应为 1 至 43200 分钟");
        this.initialWindow = Duration.ofMinutes(minutes).toMillis();
        this.db = db;
        this.orders = orders;
        this.notices = notices;
        this.packs = packs;
        this.support = support;
        this.meetings = meetings;
    }

    private Progress progress(long id) {
        return db.queryForObject("SELECT deadline,applicant,revision,validity,verified FROM handover WHERE order_id=?",
                DataClassRowMapper.newInstance(Progress.class),id);
    }

    @Transactional(readOnly=true)
    public Detail detail(Account user, long id) {
        var order = orders.selectById(id);
        if (order == null) throw Problem.missing();
        if (!user.id.equals(order.buyerId) && !user.id.equals(order.sellerId) && !"ADMIN".equals(user.roleName))
            throw Problem.denied();
        var rows = List.of(order);
        packs.attach(rows);
        meetings.attach(rows);
        support.attach(user.id,rows);
        // 复用历史订单通知。买卖双方同一事件的两条副本仅展示一次，不读取会话或申诉凭证。
        var events = new ArrayList<Event>();
        db.query("SELECT created_at,body FROM notice WHERE order_id=? ORDER BY id", (RowCallbackHandler) rs -> {
            long time = rs.getLong(1);
            String text = rs.getString(2).replaceFirst("^订单 #[0-9]+ · ","");
            if (!events.isEmpty()) {
                var last = events.get(events.size()-1);
                if (last.text.equals(text) && Math.abs(time-last.at)<2000) return;
            }
            events.add(new Event(time,text));
        },id);
        return new Detail(order,"ACCEPTED".equals(order.status) ? progress(id) : null,events);
    }

    void transition(TradeOrder order, String target, long now, boolean admin) {
        if ("ACCEPTED".equals(target)) {
            db.update("INSERT INTO handover(order_id,deadline) VALUES(?,?)",order.id,now+initialWindow);
        } else if ("ACCEPTED".equals(order.status)) {
            Progress p = progress(order.id);
            if ("COMPLETED".equals(target) && p.validity != null && !p.verified)
                throw Problem.conflict("已启用取货码，请卖家核验后再确认收货");
            if ("CANCELLED".equals(target) && p.verified && !admin)
                throw Problem.conflict("取货已核验，如有争议请联系管理员");
            db.update("DELETE FROM handover WHERE order_id=?",order.id);
        }
    }

    private TradeOrder lock(long user, long id) {
        var order = orders.lock(id);
        if (order == null) throw Problem.missing();
        if (user != order.buyerId && user != order.sellerId) throw Problem.denied();
        if (!"ACCEPTED".equals(order.status)) throw Problem.conflict("订单已不在待面交阶段");
        return order;
    }

    private void both(TradeOrder order, String text) {
        notices.send(order.buyerId,order.id,text);
        notices.send(order.sellerId,order.id,text);
    }

    @Transactional
    public void extend(long user, long id, Extension action, int revision) {
        var order = lock(user,id);
        Progress p = progress(id);
        if (revision != p.revision || p.verified) throw Problem.conflict("面交状态已变化，请刷新");
        if (action == Extension.REQUEST) {
            if (p.applicant != null) throw Problem.conflict("已有待确认的延期");
            db.update("UPDATE handover SET applicant=?, revision=revision+1 WHERE order_id=?",user,id);
            both(order,(user == order.buyerId ? "买家" : "卖家") + "申请延期一天，请另一方确认");
            return;
        }
        if (p.applicant == null || user == p.applicant) throw Problem.denied();
        boolean approve = action == Extension.APPROVE;
        long deadline = approve ? Math.max(p.deadline,System.currentTimeMillis())+DAY : p.deadline;
        db.update("""
                UPDATE handover SET applicant=NULL,revision=revision+1,deadline=?,
                reminded=CASE WHEN ? THEN FALSE ELSE reminded END WHERE order_id=?
                """,deadline,approve,id);
        both(order,approve ? "面交延期一天已确认" : "延期申请未通过");
    }

    private String hash(long id, String code) {
        try {
            byte[] data = (id + ":" + code).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Transactional
    public Code issue(long user, long id) {
        var order = lock(user,id);
        if (order.buyerId != user) throw Problem.denied();
        if (progress(id).verified) throw Problem.conflict("已经核验");
        String digits = String.format(Locale.ROOT,"%08d",random.nextInt(100000000));
        long until = System.currentTimeMillis()+300000;
        db.update("UPDATE handover SET code_hash=?,validity=?,attempts=0 WHERE order_id=?",hash(id,digits),until,id);
        return new Code(digits,until);
    }

    @Transactional
    public boolean verify(long user, long id, String code) {
        var order = lock(user,id);
        if (order.sellerId != user) throw Problem.denied();
        // 错误也要提交计数，不能抛出异常让事务回滚。
        if (db.update("""
                UPDATE handover SET attempts=attempts+1 WHERE order_id=? AND verified=FALSE
                AND attempts<5 AND validity>?
                """,id,System.currentTimeMillis()) != 1) throw Problem.conflict("取货码不可用，请买家重新生成或刷新状态");
        if (db.update("""
                UPDATE handover SET verified=TRUE,code_hash=NULL,applicant=NULL,revision=revision+1
                WHERE order_id=? AND code_hash=?
                """,id,hash(id,code)) != 1) return false;
        both(order,"卖家已核验取货码，请买家验货后确认收货");
        return true;
    }

    public List<Late> late() {
        return db.query("""
                SELECT h.order_id AS id,o.title,h.deadline,h.verified FROM handover h
                JOIN trade_order o ON h.order_id=o.id WHERE h.deadline<=? ORDER BY h.deadline LIMIT 100
                """,DataClassRowMapper.newInstance(Late.class),System.currentTimeMillis());
    }

    // 到期只提醒，不擅自结束已收款或已面交的订单。条件更新确保同一时限只通知一次。
    @Transactional
    @Scheduled(fixedDelayString="${trade.scan-ms}", initialDelayString="${trade.scan-ms}")
    public void remind() {
        long now = System.currentTimeMillis();
        for (long id : db.queryForList("""
                SELECT order_id FROM handover WHERE deadline<=? AND reminded=FALSE ORDER BY deadline LIMIT 50
                """,Long.class,now)) {
            var order = orders.lock(id);
            if ("ACCEPTED".equals(order.status) && db.update("""
                    UPDATE handover SET reminded=TRUE WHERE order_id=? AND deadline<=? AND reminded=FALSE
                    """,id,now) == 1) both(order,"面交已超时，请核实交接情况、协商延期或联系管理员");
        }
    }
}
