package cn.campustrade.model;

import com.baomidou.mybatisplus.annotation.*;

@TableName("meeting")
public class Meeting {
    @TableId(type = IdType.INPUT)
    public Long orderId;
    public Long proposedBy;
    public Long meetAt;
    public String place;
    public Boolean confirmed;
    public Integer version;
}
