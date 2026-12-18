package cn.campustrade.community;

import cn.campustrade.common.*;
import cn.campustrade.mapper.*;
import cn.campustrade.model.Item;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.stereotype.Service;

@Service
public class CommunityService {
    private final CommunityMapper community;
    private final ItemMapper items;
    private final EnrollmentMapper enrollment;

    public CommunityService(CommunityMapper community, ItemMapper items, EnrollmentMapper enrollment) {
        this.community = community;
        this.items = items;
        this.enrollment = enrollment;
    }

    public CommunityMapper.Seller seller(long user, long seller) {
        var result = community.profile(user, seller);
        if (result == null) throw Problem.missing();
        return result;
    }

    public enum Feed { FOLLOWING, SCHOOL, MATCHES }

    public Api.Page<Item> feed(long user, Feed feed, Long wantedId, String q, int page, int size) {
        if (q.length() > 64) throw Problem.bad("搜索词最长 64 个字符");
        QueryWrapper<Item> query = new QueryWrapper<Item>().eq("status","ACTIVE").gt("stock",0)
                .inSql("seller_id","SELECT id FROM account WHERE enabled=TRUE");
        if (!q.isBlank()) query.apply("LOCATE(LOWER({0}),LOWER(title))>0",q.strip());
        switch (feed) {
            case FOLLOWING -> query.apply("seller_id IN (SELECT seller_id FROM seller_follow WHERE follower_id={0})",user);
            case SCHOOL -> {
                String school = enrollment.verifiedSchool(user);
                if (school == null) throw Problem.denied();
                query.ne("seller_id",user).apply(
                        "seller_id IN (SELECT user_id FROM enrollment WHERE state='VERIFIED' AND school={0})",school);
            }
            case MATCHES -> {
                if (wantedId == null) throw Problem.bad("请先选择求购");
                var want = community.want(wantedId);
                if (want == null || !want.active()) throw Problem.missing();
                query.ne("seller_id",want.buyerId()).eq("category",want.category()).le("price",want.budget())
                        .apply("LOCATE(LOWER({0}),LOWER(title))>0",want.keyword());
            }
        }
        return Api.page(page,size,() -> items.selectCount(query),
                limit -> items.selectList(query.orderByDesc("id").last(limit)));
    }
}
