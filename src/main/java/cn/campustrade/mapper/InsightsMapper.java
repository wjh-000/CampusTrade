package cn.campustrade.mapper;

import org.apache.ibatis.annotations.Select;
import java.math.BigDecimal;
import java.util.List;

public interface InsightsMapper {
    record Sales(int dayIndex, long orders, BigDecimal amount) {}
    @Select("""
        SELECT FLOOR((created_at-#{start}) * 1.000000000 / 86400000) AS day_index, COUNT(*),SUM(amount)
        FROM wallet_entry WHERE kind='REFUND' AND created_at>=#{start} AND created_at<#{end}
        GROUP BY day_index
        """)
    List<Sales> refunds(long start,long end);

    record Growth(int dayIndex, long registrations) {}
    record CategoryCount(String category, long listings) {}

    // 用距首日零点的毫秒差分组，规避 MySQL 与 H2 会话时区不同带来的跨日问题。
    @Select("""
        SELECT FLOOR((updated_at-#{start}) * 1.000000000 / 86400000) AS day_index, COUNT(*),SUM(total)
        FROM trade_order WHERE status='COMPLETED' AND updated_at>=#{start} AND updated_at<#{end}
        GROUP BY day_index
        """)
    List<Sales> sales(long start, long end);

    @Select("""
        SELECT FLOOR((created_at-#{start}) * 1.000000000 / 86400000) AS day_index, COUNT(*)
        FROM account WHERE role_name='USER' AND created_at>=#{start} AND created_at<#{end}
        GROUP BY day_index
        """)
    List<Growth> growth(long start, long end);

    @Select("""
        SELECT i.category, COUNT(*) FROM item i JOIN account a ON a.id=i.seller_id
        WHERE i.status='ACTIVE' AND i.stock>0 AND a.enabled=TRUE
        GROUP BY i.category ORDER BY COUNT(*) DESC,i.category
        """)
    List<CategoryCount> categories();
}
