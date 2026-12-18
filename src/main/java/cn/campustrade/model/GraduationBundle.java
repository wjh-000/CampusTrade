package cn.campustrade.model;

import com.baomidou.mybatisplus.annotation.*;
import java.math.BigDecimal;
import java.util.*;

@TableName("graduation_bundle")
public class GraduationBundle {
    public record Line(long bundleId, long itemId, String title, BigDecimal price, String cover) {}
    @TableId(type=IdType.AUTO)
    public Long id;
    public Long sellerId;
    public String title;
    public String location;
    public BigDecimal total;
    public String state;
    public Long endsAt;
    @TableField(exist=false)
    public List<Line> lines = new ArrayList<>();
}
