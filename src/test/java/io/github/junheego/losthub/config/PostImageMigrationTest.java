package io.github.junheego.losthub.config;

import com.zaxxer.hikari.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import java.sql.SQLException;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class PostImageMigrationTest {
    @Test void upgradesWithoutPostsTablePreservesMessagesAndEnforcesSlotConstraints() throws Exception {
        var config=new HikariConfig();
        config.setJdbcUrl("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE");
        config.setUsername("sa"); config.setPassword("");
        try(var source=new HikariDataSource(config)) {
            Flyway.configure().dataSource(source).locations("classpath:db/migration").target("3").load().migrate();
            try(var c=source.getConnection();var s=c.createStatement()) {
                s.execute("INSERT INTO chat_rooms(id,post_id,inquirer_id) VALUES(1,10,2)");
                s.execute("INSERT INTO chat_messages(room_id,sender_id,content) VALUES(1,2,'preserved')");
            }
            var flyway=Flyway.configure().dataSource(source).locations("classpath:db/migration").target("4").load();
            assertEquals(1,flyway.migrate().migrationsExecuted);
            assertEquals(0,flyway.migrate().migrationsExecuted);
            try(var c=source.getConnection();var s=c.createStatement()) {
                try(var r=s.executeQuery("SELECT content FROM chat_messages")) { assertTrue(r.next()); assertEquals("preserved",r.getString(1)); }
                s.execute("INSERT INTO post_images(post_id,slot_no,object_key,content_type,byte_size,state) VALUES(10,1,'key1','image/png',10,'READY')");
                assertThrows(SQLException.class,()->s.execute("INSERT INTO post_images(post_id,slot_no,object_key,content_type,byte_size,state) VALUES(10,1,'key2','image/png',10,'READY')"));
                assertThrows(SQLException.class,()->s.execute("INSERT INTO post_images(post_id,slot_no,object_key,content_type,byte_size,state) VALUES(10,4,'key4','image/png',10,'READY')"));
                assertThrows(SQLException.class,()->s.execute("INSERT INTO post_images(post_id,slot_no,object_key,content_type,byte_size,state) VALUES(10,2,'key2','image/png',5242881,'READY')"));
            }
        }
    }
}
