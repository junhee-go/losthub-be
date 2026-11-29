package io.github.junheego.losthub.support;

import io.github.junheego.losthub.repository.ChatHistoryRepository;
import io.github.junheego.losthub.service.ChatHistoryService;
import io.github.junheego.losthub.session.SessionResolver;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.OptionalLong;

public final class ChatHistoryFixture implements AutoCloseable {
    public final ChatRoomFixture rooms = new ChatRoomFixture();
    public final ChatHistoryService history = serviceWith(ChatHistoryFixture::resolve);
    public final long firstRoom;
    public final long otherRoom;
    public final long newestRoom;

    public ChatHistoryFixture() throws SQLException {
        firstRoom = rooms.service.openRoom("inquirer-session", 10).room().roomId();
        otherRoom = rooms.service.openRoom("other-session", 10).room().roomId();
        newestRoom = rooms.service.openRoom("inquirer-session", 20).room().roomId();
    }

    public ChatHistoryService serviceWith(SessionResolver resolver) {
        return new ChatHistoryService(rooms.dataSource, resolver, new ChatHistoryRepository());
    }

    public long message(long roomId, long senderId, String content) throws SQLException {
        try (var connection = rooms.dataSource.getConnection();
             var statement = connection.prepareStatement(
                     "INSERT INTO chat_messages (room_id, sender_id, content) VALUES (?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, roomId);
            statement.setLong(2, senderId);
            statement.setString(3, content);
            statement.executeUpdate();
            try (var keys = statement.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    public long messageCount() throws SQLException {
        try (var connection = rooms.dataSource.getConnection(); var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT COUNT(*) FROM chat_messages")) {
            result.next();
            return result.getLong(1);
        }
    }

    private static OptionalLong resolve(String session) {
        return switch (session) {
            case "author-session" -> OptionalLong.of(1);
            case "inquirer-session" -> OptionalLong.of(2);
            case "other-session" -> OptionalLong.of(3);
            case "outsider-session" -> OptionalLong.of(5);
            default -> OptionalLong.empty();
        };
    }

    @Override
    public void close() {
        rooms.close();
    }
}
