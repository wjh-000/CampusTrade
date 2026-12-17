package cn.campustrade.model;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.annotation.JsonIgnore;

@TableName("account")
public class Account {
    @TableId(type = IdType.AUTO)
    public Long id;
    public String username;
    @JsonIgnore
    public String passwordHash;
    public String nickname;
    public String campus;
    public String roleName;
    public Boolean enabled;
    @JsonIgnore
    public Integer tokenVersion;
    public Long createdAt;
}
