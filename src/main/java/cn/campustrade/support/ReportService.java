package cn.campustrade.support;

import cn.campustrade.catalog.CatalogService;
import cn.campustrade.common.*;
import cn.campustrade.mapper.*;
import cn.campustrade.model.*;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReportService {
    public enum Action { DISMISS, BLOCK, SUSPEND }
    public record Complaint(@NotBlank @Size(max=500) String reason, @NotNull @Min(0) Integer version) {}
    public record Decision(@NotNull Action action, @NotBlank @Size(max=500) String reason) {}

    private final ItemMapper items;
    private final AccountMapper accounts;
    private final ReportMapper reports;
    private final CatalogService catalog;
    private final TradeNotices notices;

    public ReportService(ItemMapper items, AccountMapper accounts, ReportMapper reports,
                         CatalogService catalog, TradeNotices notices) {
        this.items = items;
        this.accounts = accounts;
        this.reports = reports;
        this.catalog = catalog;
        this.notices = notices;
    }

    @Transactional
    public void submit(long user, long itemId, Complaint input) {
        var item = items.lock(itemId);
        if (item == null || !"ACTIVE".equals(item.status)) throw Problem.missing();
        if (user == item.sellerId) throw Problem.bad("不能举报自己的商品");
        if (!item.version.equals(input.version)) throw Problem.conflict("商品已变化，请重新打开详情核对");
        // 快照保留当时的文字和封面，后续编辑不会改写举报依据。
        var report = new ItemReport();
        report.reporterId = user;
        report.itemId = itemId;
        report.itemVersion = item.version;
        report.title = item.title;
        report.description = item.description;
        report.cover = item.cover;
        report.reason = input.reason.strip();
        report.state = "OPEN";
        report.createdAt = report.updatedAt = System.currentTimeMillis();
        reports.insert(report);
    }

    public Api.Page<ItemReport> list(Long reporter, boolean resolved, int page, int size) {
        var q = new QueryWrapper<ItemReport>();
        if (reporter != null) q.eq("reporter_id", reporter);
        else if (resolved) q.ne("state", "OPEN");
        else q.eq("state", "OPEN");
        return Api.page(page, size, () -> reports.selectCount(q),
                limit -> reports.selectList(q.orderByDesc("id").last(limit)));
    }

    @Transactional
    public void decide(long admin, long id, Decision decision) {
        var report = reports.lock(id);
        if (report == null) throw Problem.missing();
        if (!"OPEN".equals(report.state)) throw Problem.conflict("该举报已审核");
        var item = items.selectById(report.itemId);
        if (admin == report.reporterId || admin == item.sellerId) throw Problem.denied();
        String outcome = "举报未通过";
        if (decision.action != Action.DISMISS) {
            boolean suspend = decision.action == Action.SUSPEND;
            if (suspend) {
                var update = new UpdateWrapper<Account>().eq("id", item.sellerId).ne("role_name", "ADMIN")
                        .set("enabled", false).setSql("token_version=token_version+1");
                if (accounts.update(null, update) != 1) throw Problem.bad("不能停用管理账号");
                catalog.sellerChanged(item.sellerId);
            }
            catalog.status(admin, item.id, true, false);
            outcome = suspend ? "已封禁商品并停用卖家账号" : "已封禁商品";
            notices.send(item.sellerId, null, "商品 #" + item.id + " 审核结果 · " + outcome);
        }
        accounts.audit(admin,"举报 #"+id+" · "+decision.action.name());
        report.state = decision.action.name();
        report.verdict = decision.reason.strip();
        report.reviewerId = admin;
        report.updatedAt = System.currentTimeMillis();
        reports.updateById(report);
        notices.send(report.reporterId, null, "举报 #" + id + " · " + outcome + "，可在我的举报查看处理意见");
    }
}
