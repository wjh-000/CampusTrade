package cn.campustrade.catalog;

import cn.campustrade.common.*;
import cn.campustrade.common.SearchPriceProblem.Reason;
import cn.campustrade.mapper.*;
import cn.campustrade.model.*;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.*;

@Service
public class CatalogService {
    private static final int MAX_KEYWORD_LENGTH = 64;

    public enum Category { DIGITAL, BOOKS, LIFE, SPORT, TRAVEL, OTHER }
    public enum Quality { NEW, LIKE_NEW, GOOD, USED }
    public enum Sort { NEWEST, LOW, HIGH, HOT }

    private static final String IMAGE_ID = "([0-9]|1[01]|[a-f0-9-]{36})";

    public record Form(@NotBlank @Size(max=64) String title,
                       @NotBlank @Size(max=600) String description,
                       @NotNull Category category, @NotNull Quality quality,
                       @NotBlank @Size(max=48) String location,
                       @NotNull @Pattern(regexp=IMAGE_ID) String cover,
                       @NotNull @DecimalMin("0.01") @Digits(integer=7, fraction=2) BigDecimal price,
                       @NotNull @Min(0) @Max(9999) Integer stock, Integer version,
                       @Size(max=5) List<@NotNull @Pattern(regexp=IMAGE_ID) String> gallery) {}

    private final cn.campustrade.assistant.ListingAdvisor advisor;
    private final WaitList waiting;
    private final cn.campustrade.ops.Delivery delivery;
    private final ItemMapper items;
    private final PhotoMapper photos;
    private final MarketCache cache;
    private final FavoriteMapper favorites;
    private final CommunityMapper community;

    public CatalogService(ItemMapper items, PhotoMapper photos, MarketCache cache, FavoriteMapper favorites,
                          CommunityMapper community, WaitList waiting, cn.campustrade.ops.Delivery delivery,
                        cn.campustrade.assistant.ListingAdvisor advisor) {
        this.advisor = advisor;
        this.delivery = delivery;
        this.waiting = waiting;
        this.community = community;
        this.favorites = favorites;
        this.items = items;
        this.photos = photos;
        this.cache = cache;
    }

    public Api.Page<Item> search(String q, Category category, Quality quality, BigDecimal min, BigDecimal max,
                                 Sort sort, int page, int size, Long owner, boolean admin) {
        validateSearch(q, min, max);
        var where = new QueryWrapper<Item>();
        if (owner != null) where.eq("seller_id", owner);
        else if (!admin) where.eq("status", "ACTIVE").gt("stock", 0)
                .inSql("seller_id","SELECT id FROM account WHERE enabled=TRUE");
        if (!q.isBlank()) {
            String term = q.strip().replace("!", "!!").replace("%", "!%").replace("_", "!_");
            where.apply("LOWER(title) LIKE LOWER({0}) ESCAPE '!'", "%" + term + "%");
        }
        if (category != null) where.eq("category", category.name());
        if (quality != null) where.eq("quality", quality.name());
        where.ge(min != null, "price", min).le(max != null, "price", max);
        // where 只属于本次搜索。Api.page 先统计，再按需取列表，此时才可以追加排序和分页。
        return Api.page(page, size, () -> items.selectCount(where), limit -> {
            switch (sort) {
                case LOW -> where.orderByAsc("price");
                case HIGH -> where.orderByDesc("price");
                case HOT -> where.orderByDesc("sales");
                case NEWEST -> { }
            }
            var rows = items.selectList(where.orderByDesc("id").last(limit));
            if (owner != null || admin) items.attachImages(rows);
            return rows;
        });
    }

    private static void validateSearch(String q, BigDecimal min, BigDecimal max) {
        // 先检查各项，再比较上下限。两端相等表示只查这一价格的商品。
        if (q.length() > MAX_KEYWORD_LENGTH) {
            throw Problem.bad("搜索关键词长度不能超过 " + MAX_KEYWORD_LENGTH + "，请缩短后重试");
        }
        if (min != null && min.signum() < 0) throw new SearchPriceProblem(Reason.NEGATIVE_MIN);
        if (max != null && max.signum() < 0) throw new SearchPriceProblem(Reason.NEGATIVE_MAX);
        if (min != null && max != null && min.compareTo(max) > 0) {
            throw new SearchPriceProblem(Reason.REVERSED_RANGE);
        }
    }

    @Transactional
    public Item save(long owner, Long id, Form form) {
        Item item = id == null ? new Item() : owned(owner, id, false);
        long now = System.currentTimeMillis();
        if (id == null) {
            if (form.stock == 0) throw Problem.bad("新发布的商品至少要有一件");
            item.sellerId = owner;
            item.status = "ACTIVE";
            item.sales = 0;
            item.version = 0;
            item.createdAt = now;
        } else {
            // 持有行锁后再比较页面版本，防止编辑表单覆盖刚被买走的库存。
            if (!item.version.equals(form.version)) throw Problem.conflict("库存或内容已变化，请刷新后编辑");
            item.version++;
        }
        // 兼容只认识 cover 的旧客户端。省略 gallery 保留附图，显式 [] 才清空。
        if (form.gallery != null) item.gallery = form.gallery;
        else if (id != null) {
            items.attachImages(List.of(item));
            item.gallery.remove(form.cover);
        }
        validateImages(owner, form.cover, item.gallery);
        item.title = form.title.strip();
        item.description = form.description.strip();
        item.category = form.category.name();
        item.quality = form.quality.name();
        item.location = form.location.strip();
        BigDecimal previous = item.price;
        item.price = form.price;
        int added = id == null ? 0 : form.stock - item.stock;
        item.stock = form.stock;
        item.cover = form.cover;
        item.updatedAt = now;
        if (id == null) {
            items.insert(item);
            delivery.listed(item,now);
        } else {
            items.updateById(item);
            // 改回原价也不能复活旧协议。
            if (previous.compareTo(item.price) != 0) items.retireBids(id,now);
        }
        advisor.review(item);
        if (id==null || added!=0) items.supply(item.id,id==null ? item.stock : added);
        if (id != null) items.clearImages(id);
        for (int index = 0; index < item.gallery.size(); index++) {
            items.addImage(item.id, index + 1, item.gallery.get(index));
        }
        if (previous != null && form.price.compareTo(previous) < 0
                && "ACTIVE".equals(item.status) && item.stock > 0) {
            // 价格与提醒一起提交，同价编辑、下架或无库存时都不打扰收藏者。
            community.notifyWanted(item,previous,"求购匹配 · " + item.title + " 已降至 ¥" + item.price,now);
            favorites.notifyDrop(item.id, "收藏降价 · " + item.title + "（#" + item.id + "）从 ¥"
                    + previous.toPlainString() + " 降至 ¥" + form.price.toPlainString() + "，去收藏夹查看", now);
        }
        if (added > 0) waiting.release(item.id,added);
        cache.evictOnCommit(item.id);
        return item;
    }

    @Transactional
    public Item status(long actor, long id, boolean admin, boolean active) {
        Item item = owned(actor, id, admin);
        boolean relisted = active && !"ACTIVE".equals(item.status) && item.stock > 0;
        item.status = active ? "ACTIVE" : admin ? "BLOCKED" : "OFFLINE";
        item.updatedAt = System.currentTimeMillis();
        item.version++;
        items.updateById(item);
        if (!active) items.retireBids(id,item.updatedAt);
        if (relisted && items.available(item.sellerId)) {
            community.notifyWanted(item,null,"求购匹配 · " + item.title + " 重新上架，¥" + item.price,item.updatedAt);
            waiting.release(item.id,item.stock);
        }
        cache.evictOnCommit(id);
        return item;
    }

    public void sellerChanged(long seller) {
        items.bySeller(seller).forEach(cache::evictOnCommit);
    }

    private void validateImages(long owner, String cover, List<String> gallery) {
        var all = new HashSet<>(gallery);
        if (!all.add(cover) || all.size() != gallery.size() + 1) throw Problem.bad("商品图片不能重复");
        var uploaded = all.stream().filter(id -> id.length() == 36).toList();
        if (!uploaded.isEmpty() && photos.selectCount(new QueryWrapper<Photo>()
                .eq("owner_id", owner).in("id", uploaded)) != uploaded.size()) {
            throw Problem.bad("请使用自己上传的图片");
        }
    }

    private Item owned(long actor, long id, boolean admin) {
        var item = items.lock(id);
        if (item == null) throw Problem.missing();
        if (!admin && (item.sellerId != actor || "BLOCKED".equals(item.status))) throw Problem.denied();
        return item;
    }
}
