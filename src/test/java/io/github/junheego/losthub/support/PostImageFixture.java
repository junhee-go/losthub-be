package io.github.junheego.losthub.support;

import io.github.junheego.losthub.service.PostImageService;
import io.github.junheego.losthub.storage.ObjectStorage;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public final class PostImageFixture implements AutoCloseable {
    public final ChatRoomFixture rooms = new ChatRoomFixture();
    public final MemoryStorage storage = new MemoryStorage();
    public final PostImageService service = new PostImageService(rooms.dataSource, token -> switch (token) {
        case "author" -> OptionalLong.of(1);
        case "viewer" -> OptionalLong.of(2);
        default -> OptionalLong.empty();
    }, storage);
    public PostImageFixture() throws Exception { }

    public static byte[] image(String type) throws IOException {
        var image = new BufferedImage(2, 2, type.equals("png") ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(image, type, bytes);
        return bytes.toByteArray();
    }

    public long rows() throws Exception {
        try (var c = rooms.dataSource.getConnection(); var s = c.createStatement();
             var r = s.executeQuery("SELECT COUNT(*) FROM post_images")) { r.next(); return r.getLong(1); }
    }

    @Override public void close() { service.close(); rooms.close(); }

    public static final class MemoryStorage implements ObjectStorage {
        public final ConcurrentHashMap<String, byte[]> objects = new ConcurrentHashMap<>();
        public final AtomicInteger writes = new AtomicInteger();
        public volatile boolean failPut;
        public volatile boolean failDelete;
        public volatile boolean failGet;
        @Override public void put(String key, String type, byte[] bytes) throws IOException {
            writes.incrementAndGet(); objects.put(key, bytes.clone());
            if (failPut) throw new IOException("Injected write failure after side effect");
        }
        @Override public byte[] get(String key) throws IOException {
            if (failGet || !objects.containsKey(key)) throw new IOException("Injected read failure");
            return objects.get(key).clone();
        }
        @Override public void delete(String key) throws IOException {
            if (failDelete) throw new IOException("Injected delete failure");
            objects.remove(key);
        }
    }
}
