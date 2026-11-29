package io.github.junheego.losthub.service;

import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.support.ChatHistoryFixture;
import org.junit.jupiter.api.Test;

import java.util.OptionalLong;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.List;

import static io.github.junheego.losthub.exception.ApplicationException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

class ChatMessageServiceTest {
    private ChatMessageService service(ChatHistoryFixture fixture) {
        return new ChatMessageService(fixture.rooms.dataSource, token -> switch (token) {
            case "author" -> OptionalLong.of(1);
            case "inquirer" -> OptionalLong.of(2);
            default -> OptionalLong.of(5);
        });
    }

    @Test
    void persistsServerValuesAndDeduplicatesWithinRoomAndSender() throws Exception {
        try (var fixture = new ChatHistoryFixture()) {
            var service = service(fixture);
            var first = service.send("inquirer", fixture.firstRoom, "Req-1", "안녕하세요 😀");
            assertTrue(first.created());
            assertTrue(first.message().messageId() > 0);
            assertEquals(2, first.message().senderId());
            assertNotNull(first.message().createdAt());
            var retry = service.send("inquirer", fixture.firstRoom, "Req-1", "안녕하세요 😀");
            assertFalse(retry.created());
            assertEquals(first.message(), retry.message());
            assertEquals(MESSAGE_REQUEST_CONFLICT, assertThrows(ApplicationException.class,
                    () -> service.send("inquirer", fixture.firstRoom, "Req-1", "different")).reason());
            service.send("author", fixture.firstRoom, "Req-1", "reply");
            service.send("inquirer", fixture.newestRoom, "Req-1", "other room");
            service.send("inquirer", fixture.firstRoom, "req-1", "case sensitive");
            assertEquals(4, fixture.messageCount());
        }
    }

    @Test
    void rejectsInvalidInputAndNonParticipantsWithoutWriting() throws Exception {
        try (var fixture = new ChatHistoryFixture()) {
            var service = service(fixture);
            for (String content : List.of("", " \t\n", "a".repeat(4001))) {
                assertEquals(INVALID_REQUEST, assertThrows(ApplicationException.class,
                        () -> service.send("inquirer", fixture.firstRoom, "valid", content)).reason());
            }
            assertEquals(INVALID_REQUEST, assertThrows(ApplicationException.class,
                    () -> service.send("inquirer", fixture.firstRoom, "bad id", "text")).reason());
            assertEquals(UNAUTHORIZED, assertThrows(ApplicationException.class,
                    () -> service.send(null, fixture.firstRoom, "id", "text")).reason());
            assertEquals(CHAT_ROOM_ACCESS_DENIED, assertThrows(ApplicationException.class,
                    () -> service.send("outsider", fixture.firstRoom, "id", "text")).reason());
            assertEquals(CHAT_ROOM_NOT_FOUND, assertThrows(ApplicationException.class,
                    () -> service.send("author", Long.MAX_VALUE, "id", "text")).reason());
            assertEquals(0, fixture.messageCount());
        }
    }

    @Test
    void completedAndDeletedPostsAllowRetryButNotNewMessages() throws Exception {
        try (var fixture = new ChatHistoryFixture()) {
            var service = service(fixture);
            service.send("author", fixture.firstRoom, "saved", "text");
            fixture.rooms.execute("UPDATE posts SET status='COMPLETED' WHERE id=10");
            assertFalse(service.send("author", fixture.firstRoom, "saved", "text").created());
            assertEquals(POST_NOT_ACTIVE, assertThrows(ApplicationException.class,
                    () -> service.send("author", fixture.firstRoom, "new", "text")).reason());
            fixture.rooms.execute("UPDATE posts SET status='ACTIVE', deleted_at=CURRENT_TIMESTAMP WHERE id=10");
            assertEquals(POST_NOT_ACTIVE, assertThrows(ApplicationException.class,
                    () -> service.send("author", fixture.firstRoom, "new", "text")).reason());
            assertEquals(1, fixture.messageCount());
        }
    }

    @Test
    void simultaneousRetriesCreateOnlyOneMessage() throws Exception {
        try (var fixture = new ChatHistoryFixture()) {
            var service = service(fixture);
            var executor = Executors.newFixedThreadPool(4);
            try {
                Callable<ChatMessageService.SendResult> send =
                        () -> service.send("inquirer", fixture.firstRoom, "retry", "same");
                var results = executor.invokeAll(List.of(send, send, send, send));
                long created = 0;
                long id = results.get(0).get().message().messageId();
                for (var result : results) {
                    if (result.get().created()) created++;
                    assertEquals(id, result.get().message().messageId());
                }
                assertEquals(1, created);
                assertEquals(1, fixture.messageCount());
            } finally {
                executor.shutdownNow();
            }
        }
    }
}
