package cn.campustrade.catalog;

import cn.campustrade.common.*;
import cn.campustrade.mapper.PhotoMapper;
import cn.campustrade.model.*;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import java.io.*;
import java.util.UUID;

@Tag(name = "03 商品图片")
@RestController
@RequestMapping("/api/photos")
public class PhotoController {
    private final PhotoMapper photos;

    public PhotoController(PhotoMapper photos) { this.photos = photos; }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Api<String> upload(@AuthenticationPrincipal Account user, @RequestParam MultipartFile file) {
        var photo = new Photo();
        photo.id = UUID.randomUUID().toString();
        photo.ownerId = user.id;
        // 忽略客户端文件名和 MIME。先检查像素上限，再解码并重新编码。
        try (var input = ImageIO.createImageInputStream(file.getInputStream());
             var output = new ByteArrayOutputStream()) {
            var candidates = ImageIO.getImageReaders(input);
            if (!candidates.hasNext()) throw Problem.bad("请选择 JPEG 或 PNG 照片");
            var reader = candidates.next();
            try {
                reader.setInput(input);
                String type = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                if (!type.equals("jpeg") && !type.equals("png")) throw Problem.bad("仅支持 JPEG、PNG");
                if ((long) reader.getWidth(0) * reader.getHeight(0) > 12_000_000) throw Problem.bad("图片像素过大");
                if (!ImageIO.write(reader.read(0), type, output) || output.size() > 5_000_000) {
                    throw Problem.bad("请压缩图片后重试");
                }
                photo.content = output.toByteArray();
                photo.mediaType = "image/" + type;
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException ex) {
            throw Problem.bad("图片损坏或格式不支持");
        }
        photos.insert(photo);
        return Api.ok(photo.id);
    }

    @GetMapping("/{id}")
    public ResponseEntity<byte[]> photo(@PathVariable String id) {
        var photo = photos.selectById(id);
        if (photo == null) throw Problem.missing();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(photo.mediaType)).body(photo.content);
    }
}
