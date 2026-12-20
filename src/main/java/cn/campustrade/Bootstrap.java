package cn.campustrade;

import cn.campustrade.auth.AccountService;
import cn.campustrade.mapper.*;
import cn.campustrade.model.*;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;

@Component
public class Bootstrap implements ApplicationRunner {
    private final AccountService service;
    private final AccountMapper users;
    private final ItemMapper items;
    private final boolean demo;
    private final String adminPassword;

    public Bootstrap(AccountService service, AccountMapper users, ItemMapper items,
                     @Value("${trade.seed}") boolean demo, @Value("${trade.admin-password}") String password) {
        this.service = service;
        this.users = users;
        this.items = items;
        this.demo = demo;
        this.adminPassword = password;
    }

    // 受邀体验使用临时内存库。样例商品仍可浏览，内置账户没有公开登录口令。
    @Value("${trade.invited:false}")
    private boolean invited;

    private String samplePassword() {
        return invited ? java.util.UUID.randomUUID().toString() : "Campus@123";
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!demo && adminPassword.length() < 12) throw new IllegalStateException("管理员密码至少 12 位");
        if (users.exists(new QueryWrapper<Account>().eq("role_name", "ADMIN"))) return;
        service.create("admin", demo ? samplePassword() : adminPassword, "管理员", "主校区", "ADMIN");
        if (!demo) return;
        service.create("buyer", samplePassword(), "林小禾", "主校区", "USER");
        var seller = service.create("seller", samplePassword(), "周同学", "东校区", "USER");
        // 演示图片按图集中的位置编号。倒序插入，首页始终按主键倒序展示。
        String[] data = {
            "复古微单相机 · 含套头|DIGITAL|LIKE_NEW|1599|图书馆南门|快门约三千次，带原装电池、充电器和相机包。支持现场试拍。",
            "头戴式蓝牙降噪耳机|DIGITAL|GOOD|268|东区一食堂|米白色，耳罩干净，通勤和自习都好用，附收纳袋。",
            "薄荷绿通勤自行车|TRAVEL|GOOD|180|南门车棚|毕业转让，车锁和前筐一起送。可在校内试骑。",
            "计算机考研 408 教材全套|BOOKS|GOOD|45|教学楼 A 座|三本一起出，有少量铅笔笔记，适合复习基础。",
            "青柠配色机械键盘|DIGITAL|LIKE_NEW|129|图书馆北门|手感轻，宿舍用过一个月。带线，支持现场测试。",
            "室外耐磨训练篮球 7 号|SPORT|USED|38|东区篮球场|球皮有使用痕迹，不漏气，附打气针。",
            "复古红色蘑菇小夜灯|LIFE|NEW|56|学生公寓 3 栋|暖光床头灯，搬宿舍后闲置，原包装还在。",
            "大容量通勤双肩包|LIFE|LIKE_NEW|69|大学生活动中心|可装 15 英寸电脑，有独立夹层和侧袋，背带无破损。",
            "轻量碳素羽毛球拍|SPORT|GOOD|88|体育馆|送两个羽毛球。拍框完好，手胶刚换。",
            "学习平板与手写笔|DIGITAL|GOOD|980|西区咖啡厅|用于记笔记和看网课。已恢复出厂设置，无拆修。",
            "宿舍绿植 · 小龟背竹|OTHER|NEW|18|花园长廊|带陶盆和托盘，可分享养护笔记。",
            "奶油白休闲运动鞋 39 码|OTHER|LIKE_NEW|99|东区操场|尺码偏小，只穿过一次，已清洁，鞋盒还在。"
        };
        for (int i = data.length - 1; i >= 0; i--) {
            var p = data[i].split("[|]");
            var item = new Item();
            item.title = p[0];
            item.category = p[1];
            item.quality = p[2];
            item.price = new BigDecimal(p[3]);
            item.location = p[4];
            item.description = p[5];
            item.stock = i == 10 ? 3 : 1;
            item.sales = item.version = 0;
            item.status = "ACTIVE";
            item.cover = String.valueOf(i);
            item.sellerId = seller.id;
            item.createdAt = item.updatedAt = System.currentTimeMillis() - (i + 1) * 900_000L;
            items.insert(item);
            items.supply(item.id,item.stock);
        }
    }
}
