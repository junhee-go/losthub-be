package io.github.junheego.losthub.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.junheego.losthub.config.ServerConfig;
import io.github.junheego.losthub.controller.*;
import io.github.junheego.losthub.router.Router;
import io.github.junheego.losthub.support.PostImageFixture;
import org.junit.jupiter.api.*;
import java.net.URI;
import java.net.http.*;
import java.io.ByteArrayInputStream;
import static org.junit.jupiter.api.Assertions.*;

class PostImageHttpTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newHttpClient();
    private PostImageFixture f;
    private JettyServer server;
    @BeforeEach void start() throws Exception {
        f = new PostImageFixture();
        var writer = new JsonResponseWriter(mapper);
        server = new JettyServer(new ServerConfig("127.0.0.1",0), new Router(new HealthController(writer),writer,
                null,null,new PostImageController(f.service,writer)));
        server.start();
    }
    @AfterEach void stop() throws Exception { try { server.close(); } finally { f.close(); } }

    @Test void uploadListAndReadExposeOnlyServerPathsAndValidatedBytes() throws Exception {
        var created = send("POST","/posts/10/images","author","p.png","image/png",PostImageFixture.image("png"),false);
        assertEquals(201,created.statusCode());
        var image = mapper.readTree(created.body());
        assertFalse(image.has("key")); assertFalse(image.has("objectKey"));
        assertEquals(5,image.size());
        String path = image.path("url").asText();
        assertEquals(path,created.headers().firstValue("Location").orElseThrow());
        var listed = send("GET","/posts/10/images","viewer",null,null,null,false);
        assertEquals(image,mapper.readTree(listed.body()).path("images").get(0));
        var bytes = send("GET",path,"viewer",null,null,null,false);
        assertEquals(200,bytes.statusCode());
        assertEquals("image/png",bytes.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("nosniff",bytes.headers().firstValue("X-Content-Type-Options").orElseThrow());
        assertEquals("no-store",bytes.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(image.path("byteSize").asInt(),bytes.body().length);
    }

    @Test void rejectsMissingAuthNonAuthorsInvalidFormatsIdsAndMethods() throws Exception {
        byte[] png = PostImageFixture.image("png");
        assertEquals(401,send("POST","/posts/10/images",null,"p.png","image/png",png,false).statusCode());
        assertEquals(403,send("POST","/posts/10/images","viewer","p.png","image/png",png,false).statusCode());
        assertEquals(400,send("POST","/posts/10/images","author","p.jpg","image/jpeg",png,false).statusCode());
        assertEquals(400,send("POST","/posts/10/images","author",null,"image/png",png,false).statusCode());
        assertEquals(400,send("GET","/posts/0/images","author",null,null,null,false).statusCode());
        assertEquals(400,send("GET","/posts/10/images?key=secret","author",null,null,null,false).statusCode());
        assertEquals(404,send("GET","/posts/10/images/999","viewer",null,null,null,false).statusCode());
        assertEquals("GET, POST",send("DELETE","/posts/10/images","author",null,null,null,false)
                .headers().firstValue("Allow").orElseThrow());
        assertEquals(405,send("POST","/posts/10/images/1","author","p.png","image/png",png,false).statusCode());
        assertEquals(0,f.rows());
    }

    @Test void boundsFixedAndChunkedBodiesAndServerSurvivesFailures() throws Exception {
        byte[] large = new byte[5 * 1024 * 1024 + 1];
        for (boolean chunked : new boolean[]{false,true}) {
            assertEquals(413,send("POST","/posts/10/images","author","p.png","image/png",large,chunked).statusCode());
        }
        f.storage.failPut = true;
        var failed = send("POST","/posts/10/images","author","p.png","image/png",PostImageFixture.image("png"),false);
        assertEquals(503,failed.statusCode());
        assertFalse(new String(failed.body(),java.nio.charset.StandardCharsets.UTF_8).contains("post-images/"));
        assertEquals(0,f.rows());
        assertEquals(200,send("GET","/health",null,null,null,null,false).statusCode());
    }

    @Test void deleteRemovesSelectedImageAndAllowsReplacementWithoutChangingThePost() throws Exception {
        var created = send("POST","/posts/10/images","author","p.png","image/png",PostImageFixture.image("png"),false);
        String path = mapper.readTree(created.body()).path("url").asText();
        var removed = send("DELETE",path,"author",null,null,null,false);
        assertEquals(204,removed.statusCode());
        assertEquals(0,removed.body().length);
        assertEquals("no-store",removed.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(0,mapper.readTree(send("GET","/posts/10/images","viewer",null,null,null,false).body()).path("images").size());
        assertEquals(404,send("GET",path,"viewer",null,null,null,false).statusCode());
        assertEquals(404,send("DELETE",path,"author",null,null,null,false).statusCode());
        assertTrue(f.storage.objects.isEmpty());
        assertEquals(201,send("POST","/posts/10/images","author","new.png","image/png",PostImageFixture.image("png"),false).statusCode());
    }

    @Test void deleteValidatesAuthOwnershipStateIdsQueryAndMethods() throws Exception {
        var created = send("POST","/posts/10/images","author","p.png","image/png",PostImageFixture.image("png"),false);
        long id = mapper.readTree(created.body()).path("imageId").asLong();
        String path = "/posts/10/images/"+id;
        assertEquals(401,send("DELETE",path,null,null,null,null,false).statusCode());
        var denied = send("DELETE",path,"viewer",null,null,null,false);
        assertEquals(403,denied.statusCode());
        assertEquals("POST_ACCESS_DENIED",mapper.readTree(denied.body()).path("code").asText());
        assertEquals(400,send("DELETE","/posts/10/images/0","author",null,null,null,false).statusCode());
        assertEquals(400,send("DELETE",path+"?key=other","author",null,null,null,false).statusCode());
        assertEquals(404,send("DELETE","/posts/20/images/"+id,"author",null,null,null,false).statusCode());
        var unsupported = send("PUT",path,"author",null,null,null,false);
        assertEquals(405,unsupported.statusCode());
        assertEquals("GET, DELETE",unsupported.headers().firstValue("Allow").orElseThrow());
        f.rooms.execute("UPDATE posts SET status='COMPLETED' WHERE id=10");
        assertEquals(409,send("DELETE",path,"author",null,null,null,false).statusCode());
        f.rooms.execute("UPDATE posts SET deleted_at=CURRENT_TIMESTAMP WHERE id=10");
        assertEquals(404,send("DELETE",path,"author",null,null,null,false).statusCode());
        assertEquals(1,f.storage.objects.size());
    }

    @Test void failedPhysicalDeleteReturnsAcceptedAndCleanupRemovesOnlyThatObject() throws Exception {
        var created = send("POST","/posts/10/images","author","p.png","image/png",PostImageFixture.image("png"),false);
        String path = mapper.readTree(created.body()).path("url").asText();
        f.storage.failDelete = true;
        var pending = send("DELETE",path,"author",null,null,null,false);
        assertEquals(202,pending.statusCode());
        assertEquals("DELETING",mapper.readTree(pending.body()).path("status").asText());
        assertEquals(404,send("GET",path,"author",null,null,null,false).statusCode());
        assertEquals(1,f.rows());
        assertEquals(1,f.storage.objects.size());
        f.storage.failDelete = false;
        f.service.cleanupExpired();
        assertEquals(0,f.rows());
        assertTrue(f.storage.objects.isEmpty());
    }

    private HttpResponse<byte[]> send(String method,String path,String token,String filename,String type,byte[] data,boolean chunked)
            throws Exception {
        var body = data == null ? HttpRequest.BodyPublishers.noBody() : chunked
                ? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(data)) : HttpRequest.BodyPublishers.ofByteArray(data);
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+server.localPort()+path))
                .timeout(java.time.Duration.ofSeconds(10)).method(method,body);
        if(token!=null) request.header("Authorization","Bearer "+token);
        if(filename!=null) request.header("X-File-Name",filename);
        if(type!=null) request.header("Content-Type",type);
        return http.send(request.build(),HttpResponse.BodyHandlers.ofByteArray());
    }
}
