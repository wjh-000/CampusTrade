package cn.campustrade.model;

import com.baomidou.mybatisplus.annotation.*;
import java.math.BigDecimal;

@TableName("trade_order")
public class TradeOrder {
    @TableId(type = IdType.AUTO)
    public Long id;
    public Long buyerId;
    public Long sellerId;
    public Long itemId;
    public String requestId;
    public Integer quantity;
    public String title;
    public String cover;
    public String location;
    public BigDecimal unitPrice;
    public BigDecimal total;
    public String status;
    public Long createdAt;
    public Long updatedAt;
    public Long expiresAt;
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public Meeting meeting;
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public OrderInfo info;
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
    public java.util.List<GraduationBundle.Line> bundleLines = new java.util.ArrayList<>();
}
