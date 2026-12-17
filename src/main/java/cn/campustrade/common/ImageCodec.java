package cn.campustrade.common;

import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.*;

/** 共用像素与格式检查，不共用公开图片的访问路径。 */
public final class ImageCodec {
    public record Image(String type, byte[] bytes) {}
    private ImageCodec() {}

    public static Image decode(MultipartFile file) {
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
                if (!ImageIO.write(resize(reader.read(0)), type, output) || output.size() > 5_000_000) {
                    throw Problem.bad("请压缩图片后重试");
                }
                return new Image("image/" + type, output.toByteArray());
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException ex) {
            throw Problem.bad("图片损坏或格式不支持");
        }
    }

    // 限制长边，保留宽高比和透明通道。小图不放大，避免额外模糊。
    static BufferedImage resize(BufferedImage source) {
        int edge = Math.max(source.getWidth(), source.getHeight());
        if (edge <= 1600) return source;
        int width = Math.max(1, Math.round(source.getWidth() * (1600f / edge)));
        int height = Math.max(1, Math.round(source.getHeight() * (1600f / edge)));
        var scaled = new BufferedImage(width, height, source.getColorModel().hasAlpha()
                ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        var graphics = scaled.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return scaled;
    }
}
