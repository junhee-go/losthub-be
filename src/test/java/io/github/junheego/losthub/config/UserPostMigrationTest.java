package io.github.junheego.losthub.config;

import com.zaxxer.hikari.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class UserPostMigrationTest {
    @Test void addsV5WithoutChangingExistingChatAndImageData() throws Exception {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE");
        config.setUsername("sa");config.setPassword("");
        try (var db = new HikariDataSource(config)) {
            Flyway.configure().dataSource(db).locations("classpath:db/migration").target("4").load().migrate();
            try (var c = db.getConnection(); var s = c.createStatement()) {
                s.execute("INSERT INTO chat_rooms(id,post_id,inquirer_id) VALUES(42,10,2)");
                s.execute("INSERT INTO post_images(post_id,slot_no,object_key,content_type,byte_size,state) VALUES(10,1,'legacy-key','image/png',100,'READY')");
                s.execute("INSERT INTO chat_messages(room_id,sender_id,content) VALUES(42,2,'keep history')");
            }
            var flyway = Flyway.configure().dataSource(db).locations("classpath:db/migration").load();
            assertEquals(1, flyway.migrate().migrationsExecuted);assertEquals("5", flyway.info().current().getVersion().getVersion());
            assertEquals(0, flyway.migrate().migrationsExecuted);
            try (var c = db.getConnection(); var s = c.createStatement()) {
                try (var r = s.executeQuery("SELECT COUNT(*) FROM chat_messages WHERE room_id=42")) { r.next(); assertEquals(1,r.getLong(1)); }
                try (var r = s.executeQuery("SELECT COUNT(*) FROM post_images WHERE post_id=10 AND state='READY'")) { r.next(); assertEquals(1,r.getLong(1)); }
                s.execute("INSERT INTO users(username,password_hash,created_at) VALUES('junseo','hash',CURRENT_TIMESTAMP)");
                s.execute("INSERT INTO posts(author_id,type,item_name,category,location,features,description,status,created_at) SELECT id,'FOUND','wallet','미지정','미지정','','','ACTIVE',CURRENT_TIMESTAMP FROM users");
                try (var r = s.executeQuery("SELECT id,author_id,deleted_at FROM posts")) { assertTrue(r.next()); assertTrue(r.getLong("id")>0); assertTrue(r.getLong("author_id")>0); assertNull(r.getTimestamp("deleted_at")); }
            }
        }
    }
}
