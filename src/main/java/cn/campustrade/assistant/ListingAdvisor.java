package cn.campustrade.assistant;

import cn.campustrade.common.*;
import cn.campustrade.model.*;
import cn.campustrade.mapper.PhotoMapper;
import cn.campustrade.ops.MediaStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import javax.imageio.ImageIO;
import java.io.*;
import java.util.*;

@RestController
@RequestMapping("/api")
public class ListingAdvisor {
    public record Draft(String title,String category,String description,String source) {}
    public record Hint(long id,String title,String reason) {}
    private final JdbcTemplate db;
    private final PhotoMapper photos;
    private final MediaStore media;
    private final LocalWriter writer;

    public ListingAdvisor(JdbcTemplate db,PhotoMapper photos,MediaStore media,LocalWriter writer) {
        this.db=db;
        this.photos=photos;
        this.media=media;
        this.writer=writer;
    }

    // 缩放为 8×8 的 RGB 向量。用于样本足够相似时找参考物，不认定真实品牌或成色。
    public void remember(String id,byte[] bytes) {
        try {
            var src=ImageIO.read(new ByteArrayInputStream(bytes));
            var thumb=new java.awt.image.BufferedImage(8,8,java.awt.image.BufferedImage.TYPE_INT_RGB);
            var g=thumb.createGraphics();
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(src,0,0,8,8,null);
            g.dispose();
            byte[] pixels=new byte[192];
            for (int i=0;i<64;i++) {
                int rgb=thumb.getRGB(i%8,i/8);
                for (int c=0;c<3;c++) pixels[i*3+c]=(byte)(rgb>>(8*c));
            }
            db.update("INSERT INTO photo_feature(photo_id,pixels) VALUES(?,?)",id,pixels);
        } catch (IOException e) { throw Problem.bad("图片无法读取"); }
    }

    @PostMapping("/assistant/vision")
    public Api<Draft> recognize(@AuthenticationPrincipal Account user,@RequestParam String photoId) {
        var photo=photos.selectById(photoId);
        if (photo==null || !photo.ownerId.equals(user.id)) throw Problem.missing();
        if (writer.visionEnabled()) {
            var result=writer.vision(media.read(photo.content));
            if (result.isPresent()) return Api.ok(result.get());
        }
        var target=db.queryForList("SELECT pixels FROM photo_feature WHERE photo_id=?",byte[].class,photoId);
        if (target.isEmpty()) return Api.ok(null);
        var rows=db.queryForList("""
            SELECT f.pixels,i.title,i.category FROM photo_feature f JOIN item i ON i.cover=f.photo_id
            JOIN account a ON a.id=i.seller_id WHERE i.status='ACTIVE' AND i.stock>0 AND a.enabled=TRUE
            ORDER BY i.id DESC LIMIT 500
            """);
        double best=26;
        Draft draft=null;
        for (var row:rows) {
            var sample=(byte[])row.get("pixels");
            double diff=0;
            for(int i=0;i<sample.length;i++) diff+=Math.abs((sample[i]&255)-(target.get(0)[i]&255));
            double distance=diff/sample.length;
            if (distance<best) {
                best=distance;
                draft=new Draft(row.get("title").toString(),row.get("category").toString(),
                        "转让"+row.get("title")+"，实物见图。欢迎当面检查，成色及配件请与我确认。","相似图片");
            }
        }
        return Api.ok(draft);
    }

    private static final Map<String,String> FLAGS=Map.of(
            "疑似站外收款","私下转账|先付定金|扫码转账|加微信付款|脱离平台",
            "疑似违规交易","代考|代写论文|出售学生证|出售账号|刷单返现",
            "疑似联系方式","1[3-9][0-9]{9}");
    // 在示例短语上做字符二元组近邻匹配，容忍少量插词；仅给人工提供线索。
    private static final List<String> EXAMPLES=List.of("先给我转一笔保证金","先交押金再看货",
            "考试替考包通过","出售个人实名账号","代写毕业设计论文","微信私聊先转钱");
    static boolean resemblesRisk(String text) {
        var words=HelpIndex.terms(text);
        for (String example:EXAMPLES) {
            var terms=HelpIndex.terms(example);
            long common=terms.stream().filter(words::contains).count();
            if (common>=4 && common>=terms.size()*.7) return true;
        }
        return false;
    }

    public void review(Item item) {
        String text=(item.title+item.description).replaceAll("[\\s，。._-]","");
        var risks=new ArrayList<String>();
        FLAGS.forEach((name,pattern)->{
            for(String phrase:pattern.split("[|]")) {
                if(java.util.regex.Pattern.compile(phrase).matcher(text).find()) { risks.add(name); break; }
            }
        });
        if ("NEW".equals(item.quality) && text.matches(".*(明显磨损|严重划痕|已使用多年).*"))
            risks.add("成色与描述矛盾");
        if (resemblesRisk(text)) risks.add("与风险交易样本相似");
        db.update("DELETE FROM review_hint WHERE item_id=?",item.id);
        if (!risks.isEmpty()) db.update("INSERT INTO review_hint(item_id,reason,updated_at) VALUES(?,?,?)",
                item.id,String.join("、",risks),item.updatedAt);
    }

    @GetMapping("/admin/hints")
    public Api<List<Hint>> hints() {
        return Api.ok(db.query("""
            SELECT i.id,i.title,h.reason FROM review_hint h JOIN item i ON i.id=h.item_id
            WHERE i.status='ACTIVE' ORDER BY h.updated_at DESC LIMIT 100
            """,(rs,n)->new Hint(rs.getLong(1),rs.getString(2),rs.getString(3))));
    }
}
