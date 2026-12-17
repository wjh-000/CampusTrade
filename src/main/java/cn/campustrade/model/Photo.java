package cn.campustrade.model;

import com.baomidou.mybatisplus.annotation.*;

@TableName("photo")
public class Photo {
    @TableId(type = IdType.INPUT)
    public String id;
    public Long ownerId;
    public String mediaType;
    public byte[] content;
}
