package cn.campustrade.catalog;

import cn.campustrade.common.*;
import cn.campustrade.mapper.ItemMapper;
import cn.campustrade.model.Item;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import java.math.BigDecimal;
import java.util.regex.Pattern;
import static cn.campustrade.catalog.CatalogService.*;

@RestController
@RequestMapping("/api/items")
public class DiscoverySearch {
    public record Intent(String keyword,BigDecimal ceiling,String quality) {}
    private static final Pattern PRICE=Pattern.compile("(?:不超过|至多|预算|低于|最多)\\s*([0-9]{1,7}(?:\\.[0-9]{1,2})?)元?|([0-9]{1,7}(?:\\.[0-9]{1,2})?)\\s*元?(?:以内|以下|之内)");
    private final ItemMapper items;
    private final SearchIndex index;

    public DiscoverySearch(ItemMapper items, SearchIndex index) { this.items=items; this.index=index; }

    static Intent parse(String text) {
        if (text.length()>64) throw Problem.bad("搜索词最多 64 个字符");
        var price=PRICE.matcher(text);
        BigDecimal max=null;
        if (price.find()) {
            max=new BigDecimal(price.group(1)==null?price.group(2):price.group(1));
            text=price.replaceFirst("");
        }
        String quality=text.contains("全新")?"NEW":text.contains("九成新")?"LIKE_NEW":null;
        String keyword=text.replaceAll("我想买|帮我找|适合考研的|适合学习的|全新|九成新|^(想买|求购)|^[ ，,的]+","").strip();
        return new Intent(keyword.replaceFirst("^的","").strip(),max,quality);
    }

    private QueryWrapper<Item> filter(Intent intent) {
        String term=intent.keyword().toLowerCase(Locale.ROOT);
        var q=new QueryWrapper<Item>().eq("status","ACTIVE").gt("stock",0)
                .inSql("seller_id","SELECT id FROM account WHERE enabled=TRUE")
                .le(intent.ceiling()!=null,"price",intent.ceiling())
                .eq(intent.quality()!=null,"quality",intent.quality());
        if (!term.isEmpty()) {
            for (String word:term.split("\\s+")) {
                q.and(x->x.apply("LOCATE({0},LOWER(title))>0",word)
                        .or().apply("LOCATE({0},LOWER(description))>0",word));
            }
        }
        return q;
    }

    @GetMapping("/suggest")
    public Api<List<String>> suggest(@RequestParam String q) {
        if (q.isBlank()) return Api.ok(List.of());
        return Api.ok(items.selectList(filter(parse(q)).select("title").orderByDesc("sales","id").last("LIMIT 6"))
                .stream().map(i->i.title).distinct().toList());
    }

    @GetMapping("/discover")
    public Api<Api.Page<Item>> discover(@RequestParam String q,@RequestParam(required=false) Category category,
            @RequestParam(required=false) Quality quality,@RequestParam(required=false) BigDecimal min,
            @RequestParam(required=false) BigDecimal max,@RequestParam(defaultValue="NEWEST") Sort sort,
            @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="8") int size) {
        var intent=parse(q);
        if ((min!=null && min.signum()<0)||(max!=null && max.signum()<0)||(min!=null && max!=null && min.compareTo(max)>0))
            throw Problem.bad("请检查价格范围");
        var where=filter(intent).eq(category!=null,"category",category).eq(quality!=null,"quality",quality)
                .ge(min!=null,"price",min).le(max!=null,"price",max);
        return Api.ok(Api.page(page,size,()->items.selectCount(where),limit->{
            switch (sort) {
                case LOW -> where.orderByAsc("price");
                case HIGH -> where.orderByDesc("price");
                case HOT -> where.orderByDesc("sales");
                case NEWEST -> {
                    // 只用解析为 long 的候选编号构造排序表达式，用户搜索词只作绑定参数。
                    var ids=index.rank(intent.keyword());
                    if (!ids.isEmpty()) {
                        var order=new StringBuilder("CASE id");
                        for(int i=0;i<ids.size();i++) order.append(" WHEN ").append(ids.get(i)).append(" THEN ").append(i);
                        where.orderByAsc(order.append(" ELSE 100 END").toString());
                    }
                }
            }
            return items.selectList(where.orderByDesc("id").last(limit));
        }));
    }

    // 下一页只需传上页最后一个编号，避免高偏移量扫描。
    @GetMapping("/cursor")
    public Api<List<Item>> next(@RequestParam(defaultValue="9223372036854775807") long before) {
        return Api.ok(items.selectList(filter(parse("")).lt("id",before).orderByDesc("id").last("LIMIT 20")));
    }
}
