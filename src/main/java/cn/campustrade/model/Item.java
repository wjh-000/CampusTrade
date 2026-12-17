package cn.campustrade.model;

import com.baomidou.mybatisplus.annotation.*;
import java.math.BigDecimal;

@TableName("item")
public class Item {
    @TableId(type = IdType.AUTO)
    public Long id;
    public Long sellerId;
    public String title;
    public String description;
    public String category;
    public String quality;
    public String location;
    public String cover;
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
    public java.util.List<String> gallery = new java.util.ArrayList<>();
    public BigDecimal price;
    public Integer stock;
    public Integer sales;
    public String status;
    public Integer version;
    public Long createdAt;
    public Long updatedAt;
}
