package cn.campustrade.community;

import cn.campustrade.common.*;
import cn.campustrade.mapper.*;
import cn.campustrade.mapper.EnrollmentMapper.Application;
import cn.campustrade.model.Account;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EnrollmentService {
    public enum Decision { APPROVE, REJECT, REVOKE }
    private final EnrollmentMapper applications;
    private final AccountMapper users;
    private final TradeNotices notices;

    public EnrollmentService(EnrollmentMapper applications, AccountMapper users, TradeNotices notices) {
        this.applications = applications;
        this.users = users;
        this.notices = notices;
    }

    @Transactional
    public Application apply(Account user, String school) {
        if (!"USER".equals(user.roleName)) throw Problem.denied();
        users.lockBuyer(user.id);
        long now = System.currentTimeMillis();
        String name = school.strip();
        if (name.length() < 2) throw Problem.bad("请填写学校全称");
        if (applications.get(user.id) == null) applications.create(user.id, name, now);
        else if (applications.resubmit(user.id, name, now) != 1)
            throw Problem.conflict("已有待核验或已通过的申请");
        return applications.get(user.id);
    }

    @Transactional
    public void review(long admin, long user, Decision decision, int version) {
        if (admin == user) throw Problem.denied();
        String previous = decision == Decision.REVOKE ? "VERIFIED" : "PENDING";
        String next = switch (decision) {
            case APPROVE -> "VERIFIED";
            case REJECT -> "REJECTED";
            case REVOKE -> "REVOKED";
        };
        // 旧审核页不能批准一次已经驳回并重新提交的申请。
        if (applications.review(user, admin, previous, next, version, System.currentTimeMillis()) != 1)
            throw Problem.conflict("申请已变化，请刷新后核验");
        users.audit(admin,"校园认证 #"+user+" · "+next);
        notices.send(user, null, "校园认证 · " + switch (decision) {
            case APPROVE -> "已通过，市集已开放同校筛选";
            case REJECT -> "未通过，请核对学校全称后重新提交";
            case REVOKE -> "已撤销，如需继续使用请重新申请";
        });
    }
}
