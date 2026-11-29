package io.github.junheego.losthub.storage;

import com.sun.net.httpserver.HttpServer;
import io.github.junheego.losthub.service.ImageValidator;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import java.net.*;
import java.io.IOException;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class S3ObjectStorageTest {
    @Test void environmentIsOptionalButPartialOrUnsafeConfigurationFailsClosed() throws Exception {
        try(var disabled=S3ObjectStorage.fromEnvironment(Map.of())) {
            assertFalse(disabled.configured());
            assertThrows(IOException.class,()->disabled.get("private-key"));
        }
        assertThrows(IllegalArgumentException.class,()->S3ObjectStorage.fromEnvironment(Map.of("AWS_ACCESS_KEY_ID","fake")));
        var env=new HashMap<>(Map.of("AWS_ENDPOINT_URL","storage.example.test","AWS_DEFAULT_REGION","auto",
                "AWS_S3_BUCKET_NAME","bucket","AWS_ACCESS_KEY_ID","fake-access","AWS_SECRET_ACCESS_KEY","fake-secret"));
        try(var configured=S3ObjectStorage.fromEnvironment(env)) { assertTrue(configured.configured()); }
        env.put("AWS_ENDPOINT_URL","https://user:private-token@example.test");
        var failure=assertThrows(IllegalArgumentException.class,()->S3ObjectStorage.fromEnvironment(env));
        assertFalse(failure.getMessage().contains("private-token"));
        env.put("AWS_ENDPOINT_URL","http://example.test");
        assertThrows(IllegalArgumentException.class,()->S3ObjectStorage.fromEnvironment(env));
    }

    @Test void actualSdkSignsLocalPutGetDeleteAndBoundsReadWithoutProductionAccess() throws Exception {
        var objects=new ConcurrentHashMap<String,byte[]>();
        var signed=new AtomicInteger();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            if(exchange.getRequestHeaders().getFirst("Authorization").startsWith("AWS4-HMAC-SHA256")) signed.incrementAndGet();
            String path=exchange.getRequestURI().getPath();
            switch(exchange.getRequestMethod()) {
                case "PUT" -> { objects.put(path,exchange.getRequestBody().readAllBytes()); exchange.sendResponseHeaders(200,-1); }
                case "DELETE" -> { objects.remove(path); exchange.sendResponseHeaders(204,-1); }
                default -> {
                    byte[] bytes=objects.get(path);
                    if(bytes==null) exchange.sendResponseHeaders(404,-1);
                    else { exchange.sendResponseHeaders(200,bytes.length); exchange.getResponseBody().write(bytes); }
                }
            }
            exchange.close();
        });
        server.start();
        var client=S3Client.builder().endpointOverride(URI.create("http://127.0.0.1:"+server.getAddress().getPort()))
                .region(Region.US_EAST_1).forcePathStyle(true)
                .serviceConfiguration(S3Configuration.builder().chunkedEncodingEnabled(false).build())
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("fake-access","fake-secret")))
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED).build();
        try(var storage=new S3ObjectStorage(client,"test-bucket")) {
            storage.put("generated.png","image/png",new byte[]{1,2,3});
            assertArrayEquals(new byte[]{1,2,3},storage.get("generated.png"));
            storage.delete("generated.png");
            assertTrue(objects.isEmpty());
            IOException failure=assertThrows(IOException.class,()->storage.get("generated.png"));
            assertFalse(failure.getMessage().contains("generated.png"));
            objects.put("/test-bucket/too-large.png",new byte[ImageValidator.MAX_BYTES+1]);
            assertThrows(IOException.class,()->storage.get("too-large.png"));
            assertTrue(signed.get()>=5);
        } finally { server.stop(0); }
    }
}
