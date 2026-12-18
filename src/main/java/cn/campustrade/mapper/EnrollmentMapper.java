package cn.campustrade.mapper;

import org.apache.ibatis.annotations.*;
import java.util.List;

public interface EnrollmentMapper {
    record Application(long userId, String username, String nickname, String school,
                       String state, int version, long updatedAt) {}

    String SELECT = """
        SELECT e.user_id,a.username,a.nickname,e.school,e.state,e.version,e.updated_at
        FROM enrollment e JOIN account a ON a.id=e.user_id
        """;

    @Select(SELECT + " WHERE e.user_id=#{user}")
    Application get(long user);

    @Select("SELECT COUNT(*) FROM enrollment WHERE state=#{state}")
    long count(String state);

    @Select(SELECT + " WHERE e.state=#{state} ORDER BY e.updated_at,e.user_id LIMIT #{size} OFFSET #{offset}")
    List<Application> list(String state, int size, int offset);

    @Insert("INSERT INTO enrollment(user_id,school,state,updated_at) VALUES(#{user},#{school},'PENDING',#{now})")
    int create(long user, String school, long now);

    @Update("""
        UPDATE enrollment SET state='PENDING',school=#{school},reviewer_id=NULL,
               updated_at=#{now},version=version+1 WHERE user_id=#{user} AND state IN ('REJECTED','REVOKED')
        """)
    int resubmit(long user, String school, long now);

    @Update("""
        UPDATE enrollment SET state=#{target},reviewer_id=#{admin},updated_at=#{now},version=version+1
        WHERE user_id=#{user} AND state=#{previous} AND version=#{version}
        """)
    int review(long user, long admin, String previous, String target, int version, long now);

    @Select("SELECT school FROM enrollment WHERE user_id=#{user} AND state='VERIFIED'")
    String verifiedSchool(long user);
}
