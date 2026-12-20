package cn.campustrade.catalog;

import cn.campustrade.ops.MediaStore;
import cn.campustrade.common.*;
import cn.campustrade.mapper.PhotoMapper;
import cn.campustrade.model.*;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.UUID;

@Tag(name = "03 商品图片")
@RestController
@RequestMapping("/api/photos")
public class PhotoController {
    private final cn.campustrade.assistant.ListingAdvisor advisor;
    private final MediaStore media;
    private final PhotoMapper photos;

    public PhotoController(PhotoMapper photos, MediaStore media,
                        cn.campustrade.assistant.ListingAdvisor advisor) {
        this.advisor = advisor;
        this.media = media; this.photos = photos; }

    @org.springframework.transaction.annotation.Transactional
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Api<String> upload(@AuthenticationPrincipal Account user, @RequestParam MultipartFile file) {
        var photo = new Photo();
        photo.id = UUID.randomUUID().toString();
        photo.ownerId = user.id;
        var image = ImageCodec.decode(file);
        photo.content = media.save("item",image.bytes(),image.type());
        photo.mediaType = image.type();
        photos.insert(photo);
        advisor.remember(photo.id,image.bytes());
        return Api.ok(photo.id);
    }

    @GetMapping("/{id}")
    public ResponseEntity<byte[]> photo(@PathVariable String id) {
        var photo = photos.selectById(id);
        if (photo == null) throw Problem.missing();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(photo.mediaType)).body(media.read(photo.content));
    }
}
