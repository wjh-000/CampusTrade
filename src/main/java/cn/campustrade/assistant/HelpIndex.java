package cn.campustrade.assistant;

import java.util.*;

/** 以相邻两个字符为特征，建立小型 TF-IDF 检索索引。客服只能返回经审核的项目说明。 */
public final class HelpIndex {
    public record Answer(String topic, String answer) {}
    private record Entry(String text, Answer answer) {}
    private final Map<String,Double> weights = new HashMap<>();
    private final List<Entry> examples = new ArrayList<>();

    HelpIndex() {
        add("校园认证","个人信息里打开校园认证，填学校全称。管理员线下核验后通过申请，市集就能筛选同校商品。不要上传证件。",
                "校园认证","学校认证","学生认证","学籍核验","怎么查看同校商品","同校筛选");
        add("求购","市集进求购广场，发布关键词、分类和最高预算。点匹配商品看现货，新品匹配、降到预算内和重新上架时可收到通知。",
                "求购","发布求购","如何匹配商品","求购预算","我想收东西");
        add("关注","在别人的商品详情点关注卖家。关注动态里可以查看在售商品，也可以取消关注。",
                "关注卖家","上新提醒","取消关注","关注动态");
        add("毕业清仓","毕业季专区可将本人 2 至 6 件商品打包，每件取 1 件。整包生成一单，取消也会整包归还。",
                "毕业季","毕业清仓","打包购买","怎么批量卖","清仓包");
        add("售后","确认收货后在订单中申请售后，说明原因并按需上传凭证。模拟支付在保护期内可冻结款项，线下付款由双方协商退款。",
                "如何退款","怎么申请售后","发生纠纷","申请仲裁","退货","售后","退款");
        add("支付","卖家接单后可在订单里选择模拟支付，也可以线下面交。模拟钱包只用于演示，不支持真实转账。",
                "怎么支付","如何付款","模拟钱包","充值","余额不足","提现","真实支付");
        add("取消订单","核验取货码前可在待接单或待面交的订单上取消，库存归还、模拟款原路退回。已核验请联系管理员。",
                "取消订单","不想买了","怎么取消预订","订单超时","订单取消");
        add("交易","在商品详情确认下单，等待卖家接单，在订单里预约面交。验货完成后由买家确认收货。",
                "怎么下单","确认收货","怎么购买","预约面交","卖家接单","怎么交易");
        add("优惠","市集的领券秒杀中可以领券，秒杀直接下单。单品订单最多选一个活动，清仓包不叠加优惠。",
                "怎么领取优惠券","领券","秒杀","活动优惠","优惠券");
        add("发布","点发布闲置，填名称、分类、成色、价格和面交地点。发布助手可帮你起草描述，检查后再发布。",
                "发布闲置","发布商品","商品估价","怎么定价","上传图片","怎么卖东西");
        add("取货码","待面交时打开面交与取货码，买家生成，卖家选图或输入八位数字核验，再由买家确认收货。仅当面出示，五分钟有效。",
                "怎么生成取货码","面交取货码","二维码核验","扫码取货","如何核验");
        add("延期","订单中打开面交与取货码，申请延期一天。对方同意后生效。超时会收到交易提醒，不会自动退款。",
                "面交超时","怎么延期","申请延期","面交延期");
        add("议价","在单件商品点我要议价，去订单的我的议价答复。协议一天内有效，限一件，不叠加优惠。",
                "议价","还价","砍价","接受报价","协议价下单");
        add("候补","从市集的售罄候补点开商品加入。按加入顺序发到货提醒，收到后请自行下单。",
                "候补","到货提醒","补货通知","售罄");
        add("安全","商品详情里可以举报商品。面交请选择校内公共区域，先验货，切勿向陌生人发送验证码。",
                "举报商品","被骗了","安全交易","骗子","诈骗");
        add("核验失败","输错五次或超过五分钟，需要买家重新生成取货码。再次生成会使上一张码失效。卖家核验后由买家验货确认。",
                "取货码过期怎么办","取货码输错五次","取货码失效","核验失败");
        add("订单进度","消息中心的交易通知可打开对应订单。在订单时间线能核对接单、面交与退款进度，凭证请在售后详情里查看。",
                "订单时间线","在哪看退款记录","售后进度","订单进度");
        add("搜索","输入预算和商品名，例如 300 元以内的耳机。可加全新、九成新等条件，再按价格筛选。",
                "如何搜索","怎么找便宜的商品","按预算搜索");
        add("卖家主页","打开商品详情，点卖家主页，可以核对在售商品、信用与评价，再决定是否关注。",
                "卖家信誉","卖家主页","怎么看信用","卖家评价");
        Map<String,Integer> counts = new HashMap<>();
        for (Entry entry : examples)
            for (String term : terms(entry.text)) counts.merge(term,1,Integer::sum);
        counts.forEach((term,n) -> weights.put(term,1 + Math.log((examples.size()+1.0)/(n+1))));
    }

    private void add(String topic, String response, String... phrases) {
        for (String phrase : phrases) examples.add(new Entry(phrase,new Answer(topic,response)));
    }

    static Set<String> terms(String text) {
        String clean = text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
        Set<String> terms = new HashSet<>();
        for (int i=1;i<clean.length();i++) terms.add(clean.substring(i-1,i+1));
        return terms;
    }

    private double weight(String term) { return Math.pow(weights.getOrDefault(term,2.0),2); }

    private double similarity(Set<String> query, String example) {
        Set<String> terms = terms(example);
        double dot = terms.stream().filter(query::contains).mapToDouble(this::weight).sum();
        if (dot == 0) return 0;
        double a = query.stream().mapToDouble(this::weight).sum();
        double b = terms.stream().mapToDouble(this::weight).sum();
        return dot / Math.sqrt(a*b);
    }

    Answer search(String question) {
        var query = terms(question);
        double best = 0.32;
        Answer answer = new Answer("未命中","暂时没有可靠答案。可以试试“怎么退款”“校园认证”或“毕业清仓”。我只能解释平台规则，不能代办交易。");
        for (var entry : examples) {
            double score = similarity(query,entry.text);
            if (score > best) {
                best = score;
                answer = entry.answer;
            }
        }
        // 多意图问题按分句检索，只组装命中规则，不推断用户实际订单状态。
        var sections = new LinkedHashMap<String,String>();
        for (String part:question.split("[，,？?。；]|以及|然后")) {
            var tokens=terms(part);
            var hit=examples.stream().max(Comparator.comparingDouble(e->similarity(tokens,e.text))).orElse(null);
            if (hit!=null && similarity(tokens,hit.text)>.4 && sections.size()<3)
                sections.put(hit.answer.topic(),hit.answer.answer());
        }
        return sections.size()<2 ? answer : new Answer(String.join("、",sections.keySet()),String.join("\n",sections.values()));
    }
}
