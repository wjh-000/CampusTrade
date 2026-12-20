package cn.campustrade.auth;

import cn.campustrade.common.*;
import cn.campustrade.model.Account;
import cn.campustrade.ops.MediaStore;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/me/avatar")
public class AvatarController {
    private final JdbcTemplate db;
    private final MediaStore media;

    public AvatarController(JdbcTemplate db, MediaStore media) {
        this.db=db;
        this.media=media;
    }

    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    public Api<Void> save(@AuthenticationPrincipal Account user, @RequestParam MultipartFile file) {
        var image=ImageCodec.decode(file);
        var data=media.save("avatar",image.bytes(),image.type());
        db.queryForObject("SELECT id FROM account WHERE id=? FOR UPDATE",Long.class,user.id);
        var previous=db.queryForList("SELECT content FROM avatar WHERE user_id=?",byte[].class,user.id);
        db.update("""
                INSERT INTO avatar(user_id,media_type,content) VALUES(?,?,?)
                ON DUPLICATE KEY UPDATE media_type=?,content=?
                """,user.id,image.type(),data,image.type(),data);
        previous.forEach(media::retire);
        return Api.ok(null);
    }

    @GetMapping
    public ResponseEntity<byte[]> avatar(@AuthenticationPrincipal Account user) {
        var rows=db.query("SELECT media_type,content FROM avatar WHERE user_id=?", (rs,i) ->
                ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(rs.getString(1)))
                        .body(media.read(rs.getBytes(2))),user.id);
        return rows.isEmpty()?ResponseEntity.noContent().build():rows.get(0);
    }
}
