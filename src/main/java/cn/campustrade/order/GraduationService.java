package cn.campustrade.order;

import cn.campustrade.catalog.MarketCache;
import cn.campustrade.common.*;
import cn.campustrade.mapper.*;
import cn.campustrade.model.*;
import cn.campustrade.model.GraduationBundle.Line;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class GraduationService {
    public record Pack(@NotBlank @Size(max=48) String title, @NotBlank @Size(max=48) String location,
                       @NotNull @Size(min=2,max=6) List<@NotNull @Positive Long> itemIds,
                       @NotNull @Positive @Digits(integer=7,fraction=2) BigDecimal total,
                       @Min(1) @Max(30) int days) {}
    public record Purchase(@NotNull @Positive @Digits(integer=7,fraction=2) BigDecimal expectedTotal,
                           @NotNull @Pattern(regexp="[a-zA-Z0-9_-]{8,64}") String requestId) {}

    private final cn.campustrade.catalog.WaitList waiting;
    private final BundleMapper bundles;
    private final ItemMapper items;
    private final AccountMapper users;
    private final MarketCache cache;

    public GraduationService(BundleMapper bundles, ItemMapper items, AccountMapper users, MarketCache cache,
                             cn.campustrade.catalog.WaitList waiting) {
        this.waiting = waiting;
        this.bundles = bundles;
        this.items = items;
        this.users = users;
        this.cache = cache;
    }

    @Transactional
    public GraduationBundle create(long seller, Pack form) {
        // 不同组合可能共用几件商品，统一按商品编号从小到大锁行，避免交叉等待。
        var ids = new TreeSet<>(form.itemIds);
        if (ids.size() != form.itemIds.size()) throw Problem.bad("请至少选择两件不同商品，不能重复");
        List<Item> rows = new ArrayList<>();
        for (long id : ids) {
            Item item = items.lock(id);
            if (item == null) throw Problem.missing();
            if (item.sellerId != seller) throw Problem.denied();
            if (!"ACTIVE".equals(item.status) || item.stock == 0) throw Problem.conflict("商品已下架或售罄");
            rows.add(item);
        }
        var original = rows.stream().map(i -> i.price).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (form.total.compareTo(original) >= 0) throw Problem.bad("清仓价须低于单买合计金额");
        var b = new GraduationBundle();
        b.sellerId = seller;
        b.title = form.title.strip();
        b.location = form.location.strip();
        b.total = form.total;
        b.state = "OPEN";
        b.endsAt = System.currentTimeMillis() + Duration.ofDays(form.days).toMillis();
        bundles.insert(b);
        for (var i : rows) {
            var line = new Line(b.id,i.id,i.title,i.price,i.cover);
            bundles.add(line);
            b.lines.add(line);
        }
        return b;
    }

    public Api.Page<GraduationBundle> list(long user, boolean mine, int page, int size) {
        long now = System.currentTimeMillis();
        return Api.page(page,size,() -> bundles.count(user,mine,now), ignored -> {
            var results = bundles.list(user,mine,now,size,(page-1)*size);
            if (results.isEmpty()) return results;
            var index = results.stream().collect(Collectors.toMap(b -> b.id, b -> b));
            for (var line : bundles.lines(List.copyOf(index.keySet()))) index.get(line.bundleId()).lines.add(line);
            return results;
        });
    }

    @Transactional
    public void close(long id, Account actor) {
        var b = bundles.lock(id);
        if (b == null) throw Problem.missing();
        if (!b.sellerId.equals(actor.id) && !"ADMIN".equals(actor.roleName)) throw Problem.denied();
        move(id,"OPEN","CLOSED");
    }

    Long purchased(long order) { return bundles.purchased(order); }

    /** 由下单事务调用。主订单保留第一件商品编号用于原有会话入口，其余明细按关联表读取。 */
    TradeOrder reserve(long buyer, long id, Purchase req) {
        var b = bundles.lock(id);
        if (b == null) throw Problem.missing();
        if (b.sellerId == buyer) throw Problem.bad("不能购买自己的清仓包");
        if (!"OPEN".equals(b.state) || b.total.compareTo(req.expectedTotal) != 0 || !users.selectById(b.sellerId).enabled)
            throw Problem.conflict("清仓包已失效或价格已变化");
        var lines = bundles.lines(List.of(id));
        if (lines.size() < 2) throw Problem.conflict("清仓包明细不完整");
        for (Line line : lines) {
            var item = items.lock(line.itemId());
            if (item == null || !item.sellerId.equals(b.sellerId) || !item.title.equals(line.title())
                    || !item.cover.equals(line.cover())
                    || items.reserve(line.itemId(),1,line.price(),System.currentTimeMillis()) != 1)
                throw Problem.conflict("包内商品已变化或库存不足，整包未下单");
            cache.evictOnCommit(line.itemId());
        }
        if (b.endsAt <= System.currentTimeMillis()) throw Problem.conflict("清仓活动已结束");
        move(id,"OPEN","RESERVED");
        var order = new TradeOrder();
        order.itemId = lines.get(0).itemId();
        order.buyerId = buyer;
        order.sellerId = b.sellerId;
        order.requestId = req.requestId;
        order.title = "毕业清仓 · " + b.title;
        order.cover = lines.get(0).cover();
        order.location = b.location;
        order.quantity = 1;
        order.unitPrice = order.total = b.total;
        order.bundleLines.addAll(lines);
        return order;
    }

    void bind(long order, long bundle) { bundles.bind(order,bundle); }

    /** 返回 false 表示普通单，交回原有逻辑。历史明细在取消后继续保留。 */
    boolean finish(long order, boolean completed, long now) {
        Long id = purchased(order);
        if (id == null) return false;
        move(id,"RESERVED",completed ? "SOLD" : "OPEN");
        for (var line : bundles.lines(List.of(id))) {
            int changed = completed ? items.sold(line.itemId(),1,now) : items.release(line.itemId(),1,now);
            if (changed != 1) throw Problem.conflict("清仓商品库存更新失败");
            if (!completed) waiting.release(line.itemId(),1);
            cache.evictOnCommit(line.itemId());
        }
        return true;
    }

    void attach(List<TradeOrder> rows) {
        if (rows.isEmpty()) return;
        var index = rows.stream().collect(Collectors.toMap(o -> o.id,o -> o));
        for (var l : bundles.purchasedLines(List.copyOf(index.keySet())))
            index.get(l.orderId()).bundleLines.add(new Line(l.bundleId(),l.itemId(),l.title(),l.price(),l.cover()));
    }

    private void move(long id, String from, String to) {
        if (bundles.move(id,from,to) != 1) throw Problem.conflict("清仓包状态已变化，请刷新");
    }
}
