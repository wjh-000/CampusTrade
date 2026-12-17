package cn.campustrade.model;

import com.baomidou.mybatisplus.annotation.*;

@TableName("item_report")
public class ItemReport {
    @TableId(type = IdType.AUTO)
    public Long id;
    public Long itemId;
    public Long reporterId;
    public Integer itemVersion;
    public String title;
    public String description;
    public String cover;
    public String reason;
    public String state;
    public String verdict;
    public Long reviewerId;
    public Long createdAt;
    public Long updatedAt;
}
