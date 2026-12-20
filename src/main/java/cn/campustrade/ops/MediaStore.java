package cn.campustrade.ops;

import io.minio.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** 旧图片为原始 JPEG/PNG。新对象只保存带前缀的内部引用，客户端永远不传入存储路径。 */
@Component
public class MediaStore {
    private static final String BUCKET = "campus-private";
    private final MinioClient client;
    private volatile boolean ready;

    public MediaStore(@Value("${trade.media.url:}") String endpoint,
                      @Value("${trade.media.key:}") String key,
                      @Value("${trade.media.secret:}") String secret) {
        client = endpoint.isBlank() ? null : MinioClient.builder().endpoint(endpoint).credentials(key,secret).build();
    }

    private synchronized void initialize() throws Exception {
        if (ready) return;
        if (!client.bucketExists(BucketExistsArgs.builder().bucket(BUCKET).build()))
            client.makeBucket(MakeBucketArgs.builder().bucket(BUCKET).build());
        ready = true;
    }

    public byte[] save(String prefix, byte[] image, String type) {
        if (client==null) return image;
        String key = prefix + "/" + UUID.randomUUID();
        try {
            if (!ready) initialize();
            client.putObject(PutObjectArgs.builder().bucket(BUCKET).object(key).contentType(type)
                    .stream(new ByteArrayInputStream(image),image.length,-1).build());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    if (status==STATUS_ROLLED_BACK) remove(key);
                }
            });
            return ("obj:"+key).getBytes(StandardCharsets.US_ASCII);
        } catch (Exception ex) { throw new IllegalStateException("无法保存图片",ex); }
    }

    private void remove(String key) {
        try { client.removeObject(RemoveObjectArgs.builder().bucket(BUCKET).object(key).build()); }
        catch (Exception e) { org.slf4j.LoggerFactory.getLogger(MediaStore.class).warn("图片回收失败 {}",key); }
    }

    public void retire(byte[] old) {
        if (old==null || old.length>100 || client==null) return;
        String ref = new String(old,StandardCharsets.US_ASCII);
        if (ref.startsWith("obj:avatar/"))
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { remove(ref.substring(4)); }
            });
    }

    public byte[] read(byte[] content) {
        if (content.length>100 || content[0]!='o') return content;
        String ref = new String(content,StandardCharsets.US_ASCII);
        if (!ref.startsWith("obj:")) return content;
        if (client==null) throw new IllegalStateException("需启用原对象存储");
        try (var stream = client.getObject(GetObjectArgs.builder().bucket(BUCKET).object(ref.substring(4)).build())) {
            return stream.readAllBytes();
        } catch (Exception ex) { throw new IllegalStateException("无法读取图片",ex); }
    }
}
