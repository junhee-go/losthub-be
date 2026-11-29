package io.github.junheego.losthub.service;

import io.github.junheego.losthub.exception.ApplicationException;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;

/** 이미지 확장자·MIME·실제 형식·크기와 디코딩 자원 상한을 검증한다. */
public final class ImageValidator {
    /** 입력 및 정규화 결과에 적용하는 최대 바이트 수(5 MiB)다. */
    public static final int MAX_BYTES = 5 * 1024 * 1024;

    private ImageValidator() { }

    /**
     * JPEG/PNG를 디코딩 후 재인코딩해 메타데이터와 뒤에 붙은 임의 데이터를 제거한다.
     * @param filename 경로가 아닌 원본 파일명
     * @param contentType image/jpeg 또는 image/png
     * @param bytes 최대 5 MiB의 본문
     * @return 안전하게 재인코딩한 이미지
     * @throws ApplicationException 형식·크기·디코딩 검증 실패 시
     */
    public static ImageData validate(String filename, String contentType, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new ApplicationException(ApplicationException.Reason.IMAGE_TOO_LARGE, "이미지는 1바이트 이상 5 MiB 이하여야 합니다.");
        }
        if (filename == null || filename.length() > 255 || filename.contains("/") || filename.contains("\\")
                || filename.chars().anyMatch(c -> c < 32 || c == 127)) {
            throw invalid();
        }
        String lower = filename.toLowerCase(Locale.ROOT);
        String format = lower.endsWith(".png") ? "png"
                : lower.endsWith(".jpg") || lower.endsWith(".jpeg") ? "jpeg" : "";
        String mime = "image/" + format;
        if (format.isEmpty() || !mime.equalsIgnoreCase(contentType)) throw invalid();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw invalid();
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                if (!reader.getFormatName().equalsIgnoreCase(format)) throw invalid();
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 8192 || height > 8192
                        || (long) width * height > 16_000_000) throw invalid();
                var image = reader.read(0);
                var output = new LimitedOutput();
                try (var encoded = new MemoryCacheImageOutputStream(output)) {
                    if (image == null || !ImageIO.write(image, format, encoded)) throw invalid();
                }
                byte[] clean = output.toByteArray();
                if (clean.length > MAX_BYTES) {
                    throw new ApplicationException(ApplicationException.Reason.IMAGE_TOO_LARGE, "변환된 이미지가 5 MiB를 초과합니다.");
                }
                return new ImageData(mime, clean);
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException failure) {
            throw invalid();
        }
    }

    private static ApplicationException invalid() {
        return new ApplicationException(ApplicationException.Reason.INVALID_IMAGE,
                "실제 JPEG/PNG와 일치하는 확장자·Content-Type이 필요하며, 각 변은 8192px·전체 1600만 화소 이하여야 합니다.");
    }

    private static final class LimitedOutput extends ByteArrayOutputStream {
        @Override public synchronized void write(byte[] value, int offset, int length) {
            check(length);
            super.write(value, offset, length);
        }
        @Override public synchronized void write(int value) { check(1); super.write(value); }
        private void check(int length) {
            if ((long) count + length > MAX_BYTES) {
                throw new ApplicationException(ApplicationException.Reason.IMAGE_TOO_LARGE, "변환된 이미지가 5 MiB를 초과합니다.");
            }
        }
    }

    /**
     * 이미지 응답과 저장에 사용하는 방어적 복사 값이다.
     * @param contentType 검증된 MIME 유형
     * @param bytes 이미지 내용
     */
    public record ImageData(String contentType, byte[] bytes) {
        /**
         * 바이트 배열을 복사해 보관한다.
         * @param contentType 검증된 MIME 유형
         * @param bytes 이미지 내용
         */
        public ImageData { bytes = bytes.clone(); }
        /** @return 외부 변경이 내부에 영향을 주지 않는 바이트 복사본 */
        @Override public byte[] bytes() { return bytes.clone(); }
    }
}
