package io.github.junheego.losthub.integration;

import com.zaxxer.hikari.HikariDataSource;
import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.repository.*;
import io.github.junheego.losthub.service.*;
import io.github.junheego.losthub.session.SessionResolver;
import io.github.junheego.losthub.storage.*;
import io.github.junheego.losthub.support.PostImageFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.github.junheego.losthub.exception.ApplicationException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

@Tag("infrastructure")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InfrastructureIntegrationTest {
    private IsolatedMySql mysql;
    private HikariDataSource source;
    private static final SessionResolver SESSIONS = token -> switch (token) {
        case "author" -> OptionalLong.of(1);
        case "inquirer" -> OptionalLong.of(2);
        default -> OptionalLong.empty();
    };

    @BeforeAll void start() throws Exception { mysql = new IsolatedMySql(); }
    @AfterAll void stop() throws Exception { if (mysql != null) mysql.close(); }
    @BeforeEach void schema() throws Exception {
        source = mysql.schema();
        var flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
        assertEquals(5, flyway.migrate().migrationsExecuted);
        assertEquals("5", flyway.info().current().getVersion().getVersion());
        assertEquals(0, flyway.migrate().migrationsExecuted);
        execute("INSERT INTO users(id,username,password_hash,created_at) VALUES"
                + "(1,'fixture_author','unused-test-hash',CURRENT_TIMESTAMP),"
                + "(2,'fixture_inquirer','unused-test-hash',CURRENT_TIMESTAMP)");
        execute("INSERT INTO posts(id,author_id,type,item_name,category,location,event_date,features,description,status,created_at,deleted_at,version) VALUES"
                + "(10,1,'FOUND','wallet','other','campus',NULL,'','','ACTIVE',CURRENT_TIMESTAMP,NULL,0),"
                + "(20,1,'LOST','umbrella','other','library',NULL,'','','ACTIVE',CURRENT_TIMESTAMP,NULL,0)");
    }
    @AfterEach void closeSchema() { if (source != null) source.close(); }

    @Test @Tag("mysql") void migrationsRoomUniquenessAndConcurrentRetriesUseRealInnoDb() throws Exception {
        var rooms = rooms();
        var ids = parallel(12, i -> rooms.openRoom("inquirer",10).room().roomId());
        assertEquals(1, new HashSet<>(ids).size());
        long room = ids.get(0);
        var opened = rooms.openRoom("inquirer",10).room();
        assertEquals("fixture_author", opened.authorUsername());
        assertEquals("fixture_inquirer", opened.inquirerUsername());
        var messages = new ChatMessageService(source,SESSIONS);
        var results = parallel(12, i -> messages.send("inquirer",room,"same-request","실제 MySQL 😀\n메시지"));
        assertEquals(1,results.stream().filter(ChatMessageService.SendResult::created).count());
        assertEquals(1,results.stream().map(r->r.message().messageId()).distinct().count());
        long other = rooms.openRoom("inquirer",20).room().roomId();
        messages.send("author",other,"other","다른 방");
        messages.send("author",room,"case","first");
        messages.send("author",room,"CASE","second");
        var history = new ChatHistoryService(source,SESSIONS,new ChatHistoryRepository());
        var listed = history.listRooms("author",null,100).rooms().stream()
                .filter(view -> view.room().roomId() == room).findFirst().orElseThrow().room();
        assertEquals("fixture_author", listed.authorUsername());
        assertEquals("fixture_inquirer", listed.inquirerUsername());
        var page = history.recoverMessages("inquirer",room,0,2);
        assertEquals(2,page.messages().size()); assertTrue(page.hasMore());
        var tail = history.recoverMessages("inquirer",room,page.nextAfterMessageId(),2);
        assertEquals(1,tail.messages().size()); assertFalse(tail.hasMore());
        assertTrue(tail.messages().get(0).messageId()>page.nextAfterMessageId());
        execute("UPDATE posts SET status='COMPLETED' WHERE id=10");
        assertTrue(history.recoverMessages("author",room,0,100).readOnly());
        assertEquals(POST_NOT_ACTIVE,assertThrows(ApplicationException.class,
                ()->messages.send("author",room,"blocked","blocked")).reason());
        assertEquals(0,source.getHikariPoolMXBean().getActiveConnections());
    }

    @Test @Tag("mysql") void concurrentImagesRespectDatabaseSlotsAndCheckConstraints() throws Exception {
        var memory = new PostImageFixture.MemoryStorage();
        try(var images = new PostImageService(source,SESSIONS,memory)) {
            var results = parallel(10,i->{
                try { images.upload("author",10,"test.png","image/png",PostImageFixture.image("png")); return true; }
                catch(ApplicationException failure) { assertEquals(IMAGE_LIMIT_EXCEEDED,failure.reason()); return false; }
            });
            assertEquals(3,results.stream().filter(Boolean::booleanValue).count());
            assertEquals(3,images.list("inquirer",10).size());
            assertEquals(3,memory.objects.size());
            assertThrows(java.sql.SQLException.class,()->execute("INSERT INTO post_images(post_id,slot_no,object_key,content_type,byte_size,state) VALUES(20,4,'invalid','image/png',1,'READY')"));
            assertThrows(java.sql.SQLException.class,()->execute("INSERT INTO post_images(post_id,slot_no,object_key,content_type,byte_size,state) VALUES(20,1,'oversized','image/png',5242881,'READY')"));
            long removed = images.list("author",10).get(0).imageId();
            memory.failDelete = true;
            assertFalse(images.delete("author",10,removed));
            assertEquals(2,images.list("inquirer",10).size());
            assertEquals(IMAGE_NOT_FOUND,assertThrows(ApplicationException.class,
                    ()->images.read("author",10,removed)).reason());
            memory.failDelete = false;
            assertTrue(images.delete("author",10,removed));
            assertEquals(2,memory.objects.size());
            images.upload("author",10,"replacement.png","image/png",PostImageFixture.image("png"));
            assertEquals(3,images.list("inquirer",10).size());
            execute("UPDATE posts SET deleted_at=CURRENT_TIMESTAMP WHERE id=10");
            assertEquals(POST_NOT_FOUND,assertThrows(ApplicationException.class,()->images.list("author",10)).reason());
        }
    }

    @Test @Tag("mysql") void completionCannotOvertakeMessageHoldingPostLock() throws Exception {
        long room = rooms().openRoom("inquirer",10).room().roomId();
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var blocked = new AtomicBoolean();
        var wrapped = (javax.sql.DataSource) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{javax.sql.DataSource.class},(p,m,a)->{
                    try {
                        Object value=m.invoke(source,a);
                        if(!(value instanceof java.sql.Connection c)) return value;
                        return java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{java.sql.Connection.class},(p2,m2,a2)->{
                            if(m2.getName().equals("commit") && blocked.compareAndSet(false,true)) {
                                entered.countDown();
                                if(!release.await(10,TimeUnit.SECONDS)) throw new java.sql.SQLException("Test commit timed out");
                            }
                            try { return m2.invoke(c,a2); } catch(java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
                        });
                    } catch(java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
                });
        var pool=Executors.newFixedThreadPool(2);
        try {
            var sent=pool.submit(()->new ChatMessageService(wrapped,SESSIONS).send("author",room,"locked","before completion"));
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            var completed=pool.submit(()->{execute("UPDATE posts SET status='COMPLETED' WHERE id=10");return true;});
            assertThrows(TimeoutException.class,()->completed.get(300,TimeUnit.MILLISECONDS));
            release.countDown(); assertTrue(sent.get(5,TimeUnit.SECONDS).created()); assertTrue(completed.get(5,TimeUnit.SECONDS));
        } finally { release.countDown();pool.shutdownNow(); }
    }

    @Test @Tag("bucket") void actualBucketAndMySqlUploadReadCompensateAndDeleteOnlyOwnedObjects() throws Exception {
        assertEquals("YES",System.getenv("LOSTHUB_TEST_BUCKET_WRITE"),"Explicit test-object write acknowledgement required");
        String prefix="integration-tests/losthub-"+UUID.randomUUID()+"/";
        Set<String> owned=ConcurrentHashMap.newKeySet();
        var failAfterPut=new AtomicBoolean();
        try(ObjectStorage actual=S3ObjectStorage.fromEnvironment()) {
            assertTrue(actual.configured(),"Bucket test credentials must be present");
            ObjectStorage scoped=new ObjectStorage() {
                private String key(String raw) {
                    if(!raw.matches("post-images/[a-f0-9-]{36}\\.(png|jpg)")) throw new IllegalArgumentException("Unexpected test key");
                    return prefix+raw;
                }
                @Override public void put(String raw,String type,byte[] data)throws IOException {
                    String key=key(raw);owned.add(key); actual.put(key,type,data);
                    if(failAfterPut.get()) throw new IOException("Injected failure after real upload");
                }
                @Override public byte[] get(String raw)throws IOException { return actual.get(key(raw)); }
                @Override public void delete(String raw)throws IOException { actual.delete(key(raw)); }
            };
            try(var images=new PostImageService(source,SESSIONS,scoped)) {
                var png=images.upload("author",10,"test.png","image/png",PostImageFixture.image("png"));
                byte[] bytes=images.read("inquirer",10,png.imageId()).bytes();
                assertArrayEquals(ImageValidator.validate("test.png","image/png",PostImageFixture.image("png")).bytes(),bytes);
                var jpeg=images.upload("author",10,"test.jpeg","image/jpeg",PostImageFixture.image("jpeg"));
                assertEquals("image/jpeg",images.read("inquirer",10,jpeg.imageId()).contentType());
                Set<String> successful=Set.copyOf(owned);
                failAfterPut.set(true);
                assertEquals(STORAGE_UNAVAILABLE,assertThrows(ApplicationException.class,
                        ()->images.upload("author",10,"failed.png","image/png",PostImageFixture.image("png"))).reason());
                assertEquals(2,images.list("inquirer",10).size());
                assertEquals(3,owned.size());
                var compensated=new HashSet<>(owned);compensated.removeAll(successful);
                verifyAbsent(compensated,prefix);
            } finally {
                IOException cleanupFailure=null;
                for(String key:owned) {
                    if(!key.startsWith(prefix)) throw new IllegalStateException("Refusing unowned object deletion");
                    try { actual.delete(key); }
                    catch(IOException failure) {
                        if(cleanupFailure==null) cleanupFailure=new IOException("Owned test-object deletion encountered an error.");
                        cleanupFailure.addSuppressed(failure);
                    }
                }
                try { verifyAbsent(owned,prefix); }
                catch(RuntimeException | AssertionError failure) {
                    if(cleanupFailure!=null) failure.addSuppressed(cleanupFailure);
                    throw failure;
                }
            }
        }
        System.out.println("Bucket: PNG/JPEG round trips and DB compensation passed; 3 owned test objects confirmed absent.");
    }

    private void verifyAbsent(Set<String> owned,String prefix) {
        String endpoint=System.getenv("AWS_ENDPOINT_URL");
        if(!endpoint.contains("://")) endpoint="https://"+endpoint;
        try(var client=S3Client.builder().endpointOverride(URI.create(endpoint))
                .region(Region.of(System.getenv("AWS_DEFAULT_REGION")))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(
                        System.getenv("AWS_ACCESS_KEY_ID"),System.getenv("AWS_SECRET_ACCESS_KEY"))))
                .forcePathStyle("path".equals(System.getenv("AWS_S3_URL_STYLE")))
                .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(3)).socketTimeout(Duration.ofSeconds(10)))
                .overrideConfiguration(c->c.apiCallTimeout(Duration.ofSeconds(30))).build()) {
            for(String key:owned) {
                if(!key.startsWith(prefix)) throw new IllegalStateException("Unsafe test key");
                S3Exception absent=assertThrows(S3Exception.class,()->client.headObject(b->b.bucket(System.getenv("AWS_S3_BUCKET_NAME")).key(key)));
                assertEquals(404,absent.statusCode(),"Owned test object must be absent, not inaccessible");
            }
        }
    }

    private ChatRoomService rooms() { return new ChatRoomService(source,SESSIONS,new PostChatRepository(),new ChatRoomRepository(),new UserRepository()); }
    private void execute(String sql)throws java.sql.SQLException { try(var c=source.getConnection();var s=c.createStatement()) { s.execute(sql); } }
    private <T> List<T> parallel(int count,Job<T> job)throws Exception {
        var pool=Executors.newFixedThreadPool(count);
        try {
            var calls=new ArrayList<Callable<T>>();for(int i=0;i<count;i++){int index=i;calls.add(()->job.run(index));}
            var values=new ArrayList<T>();for(var result:pool.invokeAll(calls)) values.add(result.get());return values;
        } finally { pool.shutdownNow(); }
    }
    private interface Job<T> { T run(int index)throws Exception; }
}
