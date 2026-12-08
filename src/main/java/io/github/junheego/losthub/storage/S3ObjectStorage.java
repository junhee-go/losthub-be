package io.github.junheego.losthub.storage;

import io.github.junheego.losthub.service.ImageValidator;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/** 제한된 시간·크기로 Railway의 비공개 S3 호환 Bucket에 접근한다. */
public final class S3ObjectStorage implements ObjectStorage {
    private static final String[] NAMES = {"AWS_ENDPOINT_URL", "AWS_DEFAULT_REGION", "AWS_S3_BUCKET_NAME",
            "AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY"};
    private final S3Client client;
    private final String bucket;
    private final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * 명시적인 클라이언트와 Bucket을 연결한다. 테스트에서는 로컬 S3 대역을 주입할 수 있다.
     * @param client 이 저장소가 종료 시 닫는 S3 클라이언트
     * @param bucket 실제 S3 Bucket 이름
     */
    public S3ObjectStorage(S3Client client, String bucket) {
        this.client = Objects.requireNonNull(client, "client");
        this.bucket = Objects.requireNonNull(bucket, "bucket");
    }

    /**
     * Railway AWS 환경변수를 읽는다. 모두 없으면 이미지 기능만 비활성화한다.
     * @return 명시적 자격증명·HTTPS·시간 제한을 적용한 저장소
     * @throws IllegalArgumentException 일부 변수만 있거나 형식이 잘못된 경우
     */
    public static ObjectStorage fromEnvironment() { return fromEnvironment(System.getenv()); }

    /**
     * 주입된 Railway AWS 환경변수로 HTTPS S3 호환 저장소를 구성한다.
     * @param env 필수 AWS 설정과 선택적 AWS_S3_URL_STYLE(virtual 또는 path)을 가진 환경변수
     * @return 필수 변수가 모두 없으면 비활성 저장소, 모두 유효하면 S3 호환 저장소
     * @throws IllegalArgumentException 필수 값이 일부만 있거나 공백이거나 엔드포인트·URL 방식이 잘못된 경우
     */
    static ObjectStorage fromEnvironment(Map<String, String> env) {
        long present = java.util.Arrays.stream(NAMES).filter(env::containsKey).count();
        if (present == 0) {
            return new ObjectStorage() {
                @Override public boolean configured() { return false; }
                @Override public void put(String key, String type, byte[] bytes) throws IOException { throw unavailable(); }
                @Override public byte[] get(String key) throws IOException { throw unavailable(); }
                @Override public void delete(String key) throws IOException { throw unavailable(); }
            };
        }
        for (String name : NAMES) {
            if (env.get(name) == null || env.get(name).isBlank()) {
                throw new IllegalArgumentException(name + " is required for image storage.");
            }
        }
        URI endpoint;
        try {
            String raw = env.get(NAMES[0]);
            endpoint = URI.create(raw.contains("://") ? raw : "https://" + raw);
            if (!"https".equals(endpoint.getScheme()) || endpoint.getHost() == null
                    || endpoint.getUserInfo() != null || endpoint.getQuery() != null || endpoint.getFragment() != null
                    || !(endpoint.getPath().isEmpty() || endpoint.getPath().equals("/"))) throw new IllegalArgumentException();
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("AWS_ENDPOINT_URL must be an HTTPS base endpoint.");
        }
        String style = env.getOrDefault("AWS_S3_URL_STYLE", "virtual");
        if (!style.equals("virtual") && !style.equals("path")) {
            throw new IllegalArgumentException("AWS_S3_URL_STYLE must be virtual or path.");
        }
        var client = S3Client.builder().endpointOverride(endpoint)
                .region(Region.of(env.get(NAMES[1])))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(env.get(NAMES[3]), env.get(NAMES[4]))))
                .forcePathStyle(style.equals("path"))
                .serviceConfiguration(S3Configuration.builder().chunkedEncodingEnabled(false).build())
                .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(3))
                        .socketTimeout(Duration.ofSeconds(10)))
                .overrideConfiguration(c -> c.apiCallAttemptTimeout(Duration.ofSeconds(15))
                        .apiCallTimeout(Duration.ofSeconds(30)))
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED).build();
        return new S3ObjectStorage(client, env.get(NAMES[2]));
    }

    /** {@inheritDoc} */
    @Override public void put(String key, String contentType, byte[] bytes) throws IOException {
        try {
            client.putObject(b -> b.bucket(bucket).key(key).contentType(contentType), RequestBody.fromBytes(bytes));
        } catch (RuntimeException failure) { throw unavailable(); }
    }

    /** {@inheritDoc} */
    @Override public byte[] get(String key) throws IOException {
        try (var response = client.getObject(b -> b.bucket(bucket).key(key))) {
            byte[] bytes = response.readNBytes(ImageValidator.MAX_BYTES + 1);
            if (bytes.length == 0 || bytes.length > ImageValidator.MAX_BYTES) throw unavailable();
            return bytes;
        } catch (RuntimeException failure) { throw unavailable(); }
    }

    /** {@inheritDoc} */
    @Override public void delete(String key) throws IOException {
        try { client.deleteObject(b -> b.bucket(bucket).key(key)); }
        catch (RuntimeException failure) { throw unavailable(); }
    }

    /** S3 클라이언트와 HTTP 자원을 닫는다. */
    @Override public void close() { if (closed.compareAndSet(false, true)) client.close(); }

    private static IOException unavailable() { return new IOException("Image object storage is unavailable."); }
}
