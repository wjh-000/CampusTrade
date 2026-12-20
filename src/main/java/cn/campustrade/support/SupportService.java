package cn.campustrade.support;

import cn.campustrade.ops.MediaStore;
import cn.campustrade.common.*;
import cn.campustrade.mapper.*;
import cn.campustrade.mapper.SupportMapper.Ticket;
import cn.campustrade.model.*;
import cn.campustrade.wallet.WalletService;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class SupportService {
    public record Reply(@NotNull Boolean approve, @NotBlank @Size(max=500) String reason) {}
    public record Decision(@NotNull Boolean approve, @NotBlank @Size(max=500) String reason,
                           @NotNull Long version) {}

    private final AccountMapper accounts;
    private final MediaStore media;
    private final TradeOrderMapper orders;
    private final SupportMapper cases;
    private final WalletService wallet;
    private final TradeNotices notices;

    public SupportService(TradeOrderMapper orders, SupportMapper cases, WalletService wallet, TradeNotices notices, MediaStore media, AccountMapper accounts) {
        this.accounts = accounts;
        this.media = media;
        this.orders = orders;
        this.cases = cases;
        this.wallet = wallet;
        this.notices = notices;
    }

    public void attach(long user, List<TradeOrder> rows) {
        if (rows.isEmpty()) return;
        var byId = rows.stream().collect(Collectors.toMap(o -> o.id, Function.identity()));
        for (var info : cases.facts(user, new ArrayList<>(byId.keySet()))) byId.get(info.orderId()).info = info;
    }

    public Ticket visible(Account user, long id) {
        var ticket = cases.detail(id);
        if (ticket == null || (ticket.buyerId() != user.id && ticket.sellerId() != user.id
                && !"ADMIN".equals(user.roleName))) throw Problem.missing();
        return ticket;
    }

    @Transactional
    public void apply(long buyer, long id, String reason, MultipartFile file) {
        if (reason.isBlank() || reason.length() > 500) throw Problem.bad("请填写 1 到 500 字的售后原因");
        var order = orders.lock(id);
        if (order == null) throw Problem.missing();
        if (order.buyerId != buyer) throw Problem.denied();
        if (!"COMPLETED".equals(order.status)) throw Problem.conflict("完成交易后才能申请售后");
        if (cases.detail(id) != null) throw Problem.conflict("该订单已申请过售后");
        long now = System.currentTimeMillis();
        if (now >= order.updatedAt + WalletService.PROTECTION) throw Problem.conflict("售后期已结束");
        var image = file == null || file.isEmpty() ? null : ImageCodec.decode(file);
        wallet.freeze(order, now);
        cases.create(id, reason.strip(), image != null, now);
        if (image != null) cases.saveProof(id, image.type(), media.save("proof",image.bytes(),image.type()));
        notices.send(order.sellerId, id, "买家申请售后，请在我卖出的订单中处理");
    }

    @Transactional
    public void respond(long seller, long id, Reply reply) {
        var order = orders.lock(id);
        if (order == null) throw Problem.missing();
        if (order.sellerId != seller) throw Problem.denied();
        var ticket = cases.detail(id);
        if (ticket == null) throw Problem.missing();
        // 即使两次操作发生在同一毫秒，管理员也必须读到卖家的最新回复才能裁决。
        long revision = Math.max(ticket.updatedAt() + 1, System.currentTimeMillis());
        if (cases.respond(id, reply.approve ? "APPROVED" : "DISPUTED", reply.reason.strip(), revision) != 1) {
            throw Problem.conflict("售后已处理，请刷新");
        }
        if (reply.approve) {
            wallet.resolve(order, true);
            result(ticket, true);
        } else {
            notices.send(order.buyerId, id, "卖家有异议，已提交管理员仲裁");
        }
    }

    @Transactional
    public void decide(long admin, long id, Decision decision) {
        var order = orders.lock(id);
        if (order == null) throw Problem.missing();
        if (order.buyerId == admin || order.sellerId == admin) throw Problem.denied();
        var ticket = cases.detail(id);
        if (ticket == null) throw Problem.missing();
        if (cases.decide(id, decision.approve ? "APPROVED" : "REJECTED", decision.reason.strip(),
                admin, decision.version, System.currentTimeMillis()) != 1) {
            throw Problem.conflict("售后内容已变化，请刷新后重新核对");
        }
        accounts.audit(admin,"售后订单 #"+id+(decision.approve?" · 通过退款":" · 驳回退款"));
        wallet.resolve(order, decision.approve);
        result(ticket, decision.approve);
    }

    private void result(Ticket ticket, boolean approve) {
        String text;
        if (ticket.payment() == null) {
            text = approve ? "售后通过，线下付款请双方自行交接退款，不产生钱包流水" : "售后已驳回，请查看处理意见";
        } else {
            text = approve ? "售后通过，模拟款项已全额退回买家钱包" : "售后已驳回，模拟款项结算给卖家";
        }
        notices.send(ticket.buyerId(), ticket.orderId(), text);
        notices.send(ticket.sellerId(), ticket.orderId(), text);
    }
}
