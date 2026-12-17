package cn.campustrade.model;

import com.baomidou.mybatisplus.annotation.*;
import java.math.BigDecimal;

@TableName("promotion")
public class Promotion {
    @TableId(type = IdType.AUTO)
    public Long id;
    public long itemId;
    public String kind;
    public BigDecimal discount;
    public BigDecimal minSpend;
    public int quota;
    public int remaining;
    public long startsAt;
    public long endsAt;
}
