package cn.campustrade.order;

import cn.campustrade.common.*;
import cn.campustrade.mapper.*;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.*;

@Service
public class ReviewService {
    public record Rating(@NotNull @Min(1) @Max(5) Integer stars, @NotBlank @Size(max=300) String body) {}
    public record Reputation(String nickname, int credit, BigDecimal average, Api.Page<ReviewMapper.Entry> reviews) {}
    private final TradeOrderMapper orders;
    private final ReviewMapper reviews;
    private final AccountMapper accounts;
    private final TradeNotices notices;

    public ReviewService(TradeOrderMapper orders, ReviewMapper reviews, AccountMapper accounts, TradeNotices notices) {
        this.orders = orders;
        this.reviews = reviews;
        this.accounts = accounts;
        this.notices = notices;
    }

    @Transactional
    public void review(long user, long id, Rating rating) {
        var order = orders.lock(id);
        if (order == null) throw Problem.missing();
        if (user != order.buyerId && user != order.sellerId) throw Problem.denied();
        if (!"COMPLETED".equals(order.status)) throw Problem.conflict("完成面交后才能评价");
        long target = user == order.buyerId ? order.sellerId : order.buyerId;
        // (订单, 评价人) 唯一，双方各一次。被评价者始终从订单推导。
        reviews.add(id, user, target, rating.stars, rating.body.strip(), System.currentTimeMillis());
        notices.send(target, id, "收到一条新的交易评价，可在个人信息中查看信用记录");
    }

    @Transactional(readOnly = true)
    public Reputation profile(long id, int page, int size) {
        var account = accounts.selectById(id);
        if (account == null) throw Problem.missing();
        var stats = reviews.stats(id);
        var average = stats.count() == 0 ? null : BigDecimal.valueOf(stats.sumStars())
                .divide(BigDecimal.valueOf(stats.count()), 1, RoundingMode.HALF_UP);
        int credit = Math.max(0, Math.min(100, 80 + stats.points()));
        var rows = Api.page(page, size, stats::count, limit -> reviews.received(id, size, (page - 1) * size));
        return new Reputation(account.nickname, credit, average, rows);
    }
}
