package cn.campustrade.assistant;

import cn.campustrade.catalog.CatalogService.*;
import cn.campustrade.mapper.AssistantMapper;
import cn.campustrade.mapper.AssistantMapper.Sample;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import java.math.*;
import java.util.*;

@Service
public class AssistantService {
    public record Listing(@NotBlank @Size(max=64) String title, @NotNull Category category,
                          @NotNull Quality quality, @Size(max=48) String location, @Size(max=300) String facts) {}
    public record Suggestion(String draft, String source, String tip, BigDecimal estimate,
                             BigDecimal low, BigDecimal high, int samples, int soldSamples) {}
    private record Neighbor(double score, Sample item, boolean sold) {}
    private final AssistantMapper mapper;
    private final LocalWriter writer;
    private final HelpIndex help = new HelpIndex();

    public AssistantService(AssistantMapper mapper, LocalWriter writer) {
        this.mapper = mapper;
        this.writer = writer;
    }

    public HelpIndex.Answer ask(String text) { return help.search(text); }

    public Suggestion suggest(long user, Listing input) {
        String condition = switch (input.quality) {
            case NEW -> "全新";
            case LIKE_NEW -> "几乎全新";
            case GOOD -> "轻微使用";
            case USED -> "明显使用";
        };
        String tip = switch (input.category) {
            case DIGITAL -> "建议说明型号、续航、配件与维修记录";
            case BOOKS -> "建议补充版次、笔记和缺页情况";
            case LIFE -> "建议补充尺寸、使用时长与磨损位置";
            case SPORT -> "建议补充规格、使用频率和磨损程度";
            case TRAVEL -> "建议说明车况、维修记录和交接方式";
            case OTHER -> "建议说明使用时长、配件与已知瑕疵";
        };
        String draft = "出一件" + input.title.strip() + "，成色为" + condition + "。";
        if (input.facts != null && !input.facts.isBlank()) draft += "\n" + input.facts.strip();
        if (input.location != null && !input.location.isBlank()) draft += "\n可在" + input.location.strip() + "面交。";
        draft += "欢迎私信了解细节，面交时请当面核对。";
        var polished = writer.polish(draft);
        String source = polished.isPresent() ? "OLLAMA" : "TEMPLATE";

        // 取至多五位其他卖家的相似成交或挂牌价。每个卖家只贡献一次，降低重复铺货影响。
        Set<String> query = HelpIndex.terms(input.title);
        List<Neighbor> candidates = new ArrayList<>();
        long now=System.currentTimeMillis();
        long window=java.time.Duration.ofDays(90).toMillis();
        for (var sale:mapper.sales(input.category.name(),user,now-window)) {
            var terms=HelpIndex.terms(sale.title());
            if (terms.isEmpty() || query.isEmpty()) continue;
            double match=query.stream().filter(terms::contains).count()/Math.sqrt((double)terms.size()*query.size());
            if (match<.30) continue;
            double score=match+.25*(1-(double)(now-sale.soldAt())/window)+.20;
            if (sale.quality().equals(input.quality.name())) score+=.15;
            candidates.add(new Neighbor(score,new Sample(sale.title(),sale.quality(),
                    sale.price().setScale(2,RoundingMode.HALF_UP),sale.sellerId()),true));
        }
        for (Sample sample : mapper.samples(input.category.name(),user)) {
            Set<String> other = HelpIndex.terms(sample.title());
            if (query.isEmpty() || other.isEmpty()) continue;
            long common = query.stream().filter(other::contains).count();
            double score = common / Math.sqrt((double)query.size() * other.size());
            if (score >= 0.30) candidates.add(new Neighbor(score +
                    (sample.quality().equals(input.quality.name()) ? .15 : 0),sample,false));
        }
        candidates.sort(Comparator.comparingDouble(Neighbor::score).reversed());
        Set<Long> sellers = new HashSet<>();
        var selected = candidates.stream().filter(s -> sellers.add(s.item().sellerId())).limit(5).toList();
        int sold = (int)selected.stream().filter(Neighbor::sold).count();
        var prices = selected.stream().map(Neighbor::item).map(Sample::price).sorted().toList();
        int n = prices.size();
        if (n == 0) return new Suggestion(polished.orElse(draft),source,tip,null,null,null,0,0);
        BigDecimal median = prices.get((n-1)/2).add(prices.get(n/2)).divide(BigDecimal.valueOf(2),2,RoundingMode.HALF_UP);
        return new Suggestion(polished.orElse(draft),source,tip,median,prices.get(0),prices.get(n-1),n,sold);
    }
}
