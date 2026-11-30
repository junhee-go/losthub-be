package io.github.junheego.losthub.service;

import io.github.junheego.losthub.exception.ApplicationException;
import io.github.junheego.losthub.session.SessionResolver;
import io.github.junheego.losthub.support.ChatHistoryFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChatHistoryServiceTest {
    private ChatHistoryFixture fixture;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new ChatHistoryFixture();
    }

    @AfterEach
    void close() {
        fixture.close();
    }

    @Test
    void listsOnlyParticipatingRoomsForAuthorAndInquirer() throws Exception {
        var author = fixture.history.listRooms("author-session", null, 100);
        assertEquals(List.of(fixture.newestRoom, fixture.otherRoom, fixture.firstRoom),
                author.rooms().stream().map(view -> view.room().roomId()).toList());
        var inquirer = fixture.history.listRooms("inquirer-session", null, 100);
        assertEquals(List.of(fixture.newestRoom, fixture.firstRoom),
                inquirer.rooms().stream().map(view -> view.room().roomId()).toList());
        assertEquals(1, fixture.history.listRooms("other-session", null, 100).rooms().size());
        assertEquals(1, author.rooms().get(0).room().authorId());
        assertEquals("author", inquirer.rooms().get(0).room().authorUsername());
        assertEquals("inquirer", inquirer.rooms().get(0).room().inquirerUsername());
        assertEquals("other", author.rooms().get(1).room().inquirerUsername());
        assertFalse(author.hasMore());
        assertNull(author.nextBeforeRoomId());
    }

    @Test
    void missingLegacyUserDoesNotHideReadonlyRoomOrMessages() throws Exception {
        fixture.message(fixture.firstRoom, 2, "preserved");
        fixture.rooms.execute("DELETE FROM users WHERE id = 2");
        fixture.rooms.execute("UPDATE users SET username = '새이름' WHERE id = 1");
        fixture.rooms.execute("UPDATE posts SET status = 'COMPLETED', deleted_at = CURRENT_TIMESTAMP WHERE id = 10");
        var room = fixture.history.listRooms("author-session", null, 100).rooms().stream()
                .filter(view -> view.room().roomId() == fixture.firstRoom).findFirst().orElseThrow();
        assertEquals("새이름", room.room().authorUsername());
        assertNull(room.room().inquirerUsername());
        assertTrue(room.room().readOnly());
        assertEquals("preserved", room.lastMessage().content());
        assertEquals(1, fixture.history.listMessages("author-session", fixture.firstRoom, null, 20).messages().size());
    }

    @Test
    void emptyRoomsAndMessagesReturnEmptyPages() throws Exception {
        var rooms = fixture.history.listRooms("outsider-session", null, 20);
        assertTrue(rooms.rooms().isEmpty());
        assertNull(rooms.nextBeforeRoomId());
        assertFalse(rooms.hasMore());
        var messages = fixture.history.listMessages("inquirer-session", fixture.firstRoom, null, 50);
        assertTrue(messages.messages().isEmpty());
        assertNull(messages.nextBeforeMessageId());
        assertFalse(messages.hasMore());
        assertFalse(messages.readOnly());
    }

    @Test
    void includesLatestMessageAndNullPreviewForRoomWithoutMessages() throws Exception {
        fixture.message(fixture.firstRoom, 2, "first");
        long latestId = fixture.message(fixture.firstRoom, 1, "찾았어요 😀\n\"분실물\"");
        var page = fixture.history.listRooms("inquirer-session", null, 20);
        assertNull(page.rooms().get(0).lastMessage());
        var last = page.rooms().get(1).lastMessage();
        assertEquals(latestId, last.messageId());
        assertEquals(fixture.firstRoom, last.roomId());
        assertEquals(1, last.senderId());
        assertEquals("찾았어요 😀\n\"분실물\"", last.content());
        assertNotNull(Instant.parse(last.createdAt()));
    }

    @Test
    void roomCursorIsExclusiveAndStableWhenNewRoomIsAdded() throws Exception {
        var first = fixture.history.listRooms("author-session", null, 1);
        assertTrue(first.hasMore());
        assertEquals(fixture.newestRoom, first.nextBeforeRoomId());
        fixture.rooms.service.openRoom("other-session", 20);

        var second = fixture.history.listRooms("author-session", first.nextBeforeRoomId(), 1);
        assertEquals(fixture.otherRoom, second.rooms().get(0).room().roomId());
        assertTrue(second.hasMore());
        var third = fixture.history.listRooms("author-session", second.nextBeforeRoomId(), 1);
        assertEquals(fixture.firstRoom, third.rooms().get(0).room().roomId());
        assertFalse(third.hasMore());
        assertNull(third.nextBeforeRoomId());
        assertTrue(fixture.history.listRooms("author-session", fixture.firstRoom, 20).rooms().isEmpty());
    }

    @Test
    void messagePagesUseRoomScopedExclusiveIdsWithoutDuplicates() throws Exception {
        long firstId = fixture.message(fixture.firstRoom, 2, "oldest");
        fixture.message(fixture.otherRoom, 3, "private to another room");
        long secondId = fixture.message(fixture.firstRoom, 1, "middle");
        long thirdId = fixture.message(fixture.firstRoom, 2, "latest");
        fixture.rooms.execute("UPDATE chat_messages SET created_at = '2026-01-01 00:00:00'");

        var first = fixture.history.listMessages("inquirer-session", fixture.firstRoom, null, 2);
        assertEquals(List.of(thirdId, secondId), first.messages().stream().map(message -> message.messageId()).toList());
        assertTrue(first.hasMore());
        assertEquals(secondId, first.nextBeforeMessageId());
        fixture.message(fixture.firstRoom, 1, "arrived after page one");
        var second = fixture.history.listMessages("inquirer-session", fixture.firstRoom, first.nextBeforeMessageId(), 2);
        assertEquals(List.of(firstId), second.messages().stream().map(message -> message.messageId()).toList());
        assertFalse(second.hasMore());
        assertNull(second.nextBeforeMessageId());
        assertTrue(fixture.history.listMessages("inquirer-session", fixture.firstRoom, firstId, 2).messages().isEmpty());
        assertEquals(5, fixture.messageCount());
    }

    @Test
    void bothParticipantsCanReadButNonparticipantCannotReadEvenEmptyPage() throws Exception {
        fixture.message(fixture.firstRoom, 2, "only for participants");
        assertEquals(1, fixture.history.listMessages("author-session", fixture.firstRoom, null, 50).messages().size());
        assertEquals(1, fixture.history.listMessages("inquirer-session", fixture.firstRoom, null, 50).messages().size());
        assertReason(ApplicationException.Reason.CHAT_ROOM_ACCESS_DENIED,
                () -> fixture.history.listMessages("other-session", fixture.firstRoom, null, 50));
        assertReason(ApplicationException.Reason.CHAT_ROOM_ACCESS_DENIED,
                () -> fixture.history.listMessages("outsider-session", fixture.firstRoom, 1L, 50));
        assertReason(ApplicationException.Reason.CHAT_ROOM_NOT_FOUND,
                () -> fixture.history.listMessages("inquirer-session", Long.MAX_VALUE, null, 50));
    }

    @Test
    void completedAndDeletedPostsPreserveReadableHistoryAndReadonlyFlag() throws Exception {
        fixture.message(fixture.firstRoom, 1, "preserved");
        fixture.rooms.execute("UPDATE posts SET status = 'COMPLETED' WHERE id = 10");
        assertTrue(fixture.history.listMessages("inquirer-session", fixture.firstRoom, null, 50).readOnly());
        assertTrue(fixture.history.listRooms("other-session", null, 20).rooms().get(0).room().readOnly());
        fixture.rooms.execute("UPDATE posts SET status = 'ACTIVE', deleted_at = CURRENT_TIMESTAMP WHERE id = 10");
        var page = fixture.history.listMessages("author-session", fixture.firstRoom, null, 50);
        assertTrue(page.readOnly());
        assertEquals("preserved", page.messages().get(0).content());
        assertEquals(1, fixture.messageCount());
    }

    @Test
    void validatesLimitsIdsAndSessionsAndFailsClosedWithoutAuthentication() {
        for (int limit : new int[]{-1, 0, 101, Integer.MAX_VALUE}) {
            assertReason(ApplicationException.Reason.INVALID_REQUEST,
                    () -> fixture.history.listRooms("author-session", null, limit));
            assertReason(ApplicationException.Reason.INVALID_REQUEST,
                    () -> fixture.history.listMessages("author-session", fixture.firstRoom, null, limit));
        }
        assertReason(ApplicationException.Reason.INVALID_REQUEST,
                () -> fixture.history.listRooms("author-session", 0L, 20));
        assertReason(ApplicationException.Reason.INVALID_REQUEST,
                () -> fixture.history.listMessages("author-session", 0, null, 20));
        assertReason(ApplicationException.Reason.INVALID_REQUEST,
                () -> fixture.history.listMessages("author-session", fixture.firstRoom, -1L, 20));
        for (String token : new String[]{null, "", "expired-session", "logged-out-session", "bad token"}) {
            assertReason(ApplicationException.Reason.UNAUTHORIZED,
                    () -> fixture.history.listRooms(token, null, 20));
            assertReason(ApplicationException.Reason.UNAUTHORIZED,
                    () -> fixture.history.listMessages(token, fixture.firstRoom, null, 50));
        }
        var unavailable = fixture.serviceWith(SessionResolver.unavailable());
        assertReason(ApplicationException.Reason.AUTHENTICATION_UNAVAILABLE,
                () -> unavailable.listRooms("author-session", null, 20));
        assertReason(ApplicationException.Reason.AUTHENTICATION_UNAVAILABLE,
                () -> unavailable.listMessages("author-session", fixture.firstRoom, null, 50));
    }

    @Test
    void exactPageSizeHasNoNextPageAndMaximumLimitWorks() throws Exception {
        for (int index = 0; index < 101; index++) {
            fixture.message(fixture.firstRoom, 1, "message-" + index);
        }
        var first = fixture.history.listMessages("author-session", fixture.firstRoom, null, 100);
        assertEquals(100, first.messages().size());
        assertTrue(first.hasMore());
        var last = fixture.history.listMessages("author-session", fixture.firstRoom, first.nextBeforeMessageId(), 1);
        assertEquals(1, last.messages().size());
        assertFalse(last.hasMore());
        assertNull(last.nextBeforeMessageId());
        assertFalse(fixture.history.listRooms("author-session", null, 3).hasMore());
    }

    @Test
    void sqlFailuresReleaseConnectionAndDoNotChangeStoredMessages() throws Exception {
        fixture.message(fixture.firstRoom, 1, "survives");
        fixture.rooms.execute("DROP TABLE posts");
        assertThrows(SQLException.class, () -> fixture.history.listRooms("author-session", null, 20));
        assertThrows(SQLException.class,
                () -> fixture.history.listMessages("author-session", fixture.firstRoom, null, 50));
        assertEquals(1, fixture.messageCount());
        assertEquals(0, fixture.rooms.dataSource.getHikariPoolMXBean().getActiveConnections());
    }

    @Test
    void recoveryPagesAreAscendingRoomScopedAndKeepCursorWhenEmpty() throws Exception {
        long first = fixture.message(fixture.firstRoom, 2, "first");
        fixture.message(fixture.otherRoom, 3, "private");
        long second = fixture.message(fixture.firstRoom, 1, "second");
        long third = fixture.message(fixture.firstRoom, 2, "third");
        var page = fixture.history.recoverMessages("author-session", fixture.firstRoom, 0, 2);
        assertEquals(List.of(first, second), page.messages().stream().map(m -> m.messageId()).toList());
        assertEquals(second, page.nextAfterMessageId());
        assertTrue(page.hasMore());
        long fourth = fixture.message(fixture.firstRoom, 1, "arrived between pages");
        var tail = fixture.history.recoverMessages("inquirer-session", fixture.firstRoom, page.nextAfterMessageId(), 2);
        assertEquals(List.of(third, fourth), tail.messages().stream().map(m -> m.messageId()).toList());
        assertEquals(fourth, tail.nextAfterMessageId());
        assertFalse(tail.hasMore());
        var empty = fixture.history.recoverMessages("author-session", fixture.firstRoom, fourth, 100);
        assertTrue(empty.messages().isEmpty());
        assertEquals(fourth, empty.nextAfterMessageId());
        assertFalse(empty.hasMore());
        assertEquals(0, fixture.history.recoverMessages("author-session", fixture.newestRoom, 0, 50).nextAfterMessageId());
        assertEquals(Long.MAX_VALUE, fixture.history.recoverMessages("author-session", fixture.firstRoom,
                Long.MAX_VALUE, 50).nextAfterMessageId());
    }

    @Test
    void recoveryValidatesAuthorizationAndInputsEvenForEmptyResults() {
        assertReason(ApplicationException.Reason.UNAUTHORIZED,
                () -> fixture.history.recoverMessages(null, fixture.firstRoom, 0, 50));
        assertReason(ApplicationException.Reason.UNAUTHORIZED,
                () -> fixture.history.recoverMessages("expired-session", fixture.firstRoom, 0, 50));
        assertReason(ApplicationException.Reason.CHAT_ROOM_ACCESS_DENIED,
                () -> fixture.history.recoverMessages("other-session", fixture.firstRoom, Long.MAX_VALUE, 50));
        assertReason(ApplicationException.Reason.CHAT_ROOM_NOT_FOUND,
                () -> fixture.history.recoverMessages("author-session", Long.MAX_VALUE, 0, 50));
        assertReason(ApplicationException.Reason.INVALID_REQUEST,
                () -> fixture.history.recoverMessages("author-session", fixture.firstRoom, -1, 50));
        assertReason(ApplicationException.Reason.INVALID_REQUEST,
                () -> fixture.history.recoverMessages("author-session", 0, 0, 50));
        for (int limit : new int[]{0, -1, 101}) {
            assertReason(ApplicationException.Reason.INVALID_REQUEST,
                    () -> fixture.history.recoverMessages("author-session", fixture.firstRoom, 0, limit));
        }
        assertReason(ApplicationException.Reason.AUTHENTICATION_UNAVAILABLE,
                () -> fixture.serviceWith(SessionResolver.unavailable())
                        .recoverMessages("author-session", fixture.firstRoom, 0, 50));
    }

    @Test
    void recoveryPreservesCompletedDeletedHistoryAndDoesNotWrite() throws Exception {
        fixture.message(fixture.firstRoom, 1, "saved");
        for (String update : List.of("status='COMPLETED'", "deleted_at=CURRENT_TIMESTAMP")) {
            fixture.rooms.execute("UPDATE posts SET " + update + " WHERE id=10");
            var page = fixture.history.recoverMessages("inquirer-session", fixture.firstRoom, 0, 50);
            assertTrue(page.readOnly());
            assertEquals("saved", page.messages().get(0).content());
        }
        assertEquals(1, fixture.messageCount());
    }

    @Test
    void recoverySqlFailureReleasesConnectionWithoutAdvancingAnyStoredState() throws Exception {
        fixture.message(fixture.firstRoom, 1, "saved");
        fixture.rooms.execute("DROP TABLE posts");
        assertThrows(SQLException.class,
                () -> fixture.history.recoverMessages("author-session", fixture.firstRoom, 0, 50));
        assertEquals(1, fixture.messageCount());
        assertEquals(0, fixture.rooms.dataSource.getHikariPoolMXBean().getActiveConnections());
    }

    @Test
    void migrationEnforcesRoomForeignKeyAndMessageContentConstraints() {
        assertThrows(SQLException.class, () -> fixture.message(Long.MAX_VALUE, 1, "orphan"));
        assertThrows(SQLException.class, () -> fixture.message(fixture.firstRoom, 0, "invalid sender"));
        assertThrows(SQLException.class, () -> fixture.message(fixture.firstRoom, 1, " "));
        assertThrows(SQLException.class, () -> fixture.message(fixture.firstRoom, 1, "x".repeat(4001)));
    }

    private void assertReason(ApplicationException.Reason reason, org.junit.jupiter.api.function.Executable action) {
        assertEquals(reason, assertThrows(ApplicationException.class, action).reason());
    }
}
