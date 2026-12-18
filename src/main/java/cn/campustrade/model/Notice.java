package cn.campustrade.model;

import com.baomidou.mybatisplus.annotation.*;

@TableName("notice")
public class Notice {
    @TableId(type = IdType.AUTO)
    public Long id;
    public Long userId;
    public Long orderId;
    public Long itemId;
    public String body;
    public Boolean seen;
    public Long createdAt;
}
