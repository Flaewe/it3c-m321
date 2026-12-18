package ch.benedict.m321.chatservice.history;

import ch.benedict.m321.chatservice.dto.ChatMessage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Liest den Verlauf eines Raums aus der Tabelle message.
 *
 * <p>Der chat-service liest hier nur. Geschrieben wird die Tabelle allein
 * vom batch-writer, der sie auch angelegt hat (Spec batch-writer 4.1).
 * So bleibt die Trennung aus PLANUNG.md erhalten: einer schreibt, einer
 * liest.
 */
@Repository
@RequiredArgsConstructor
public class MessageHistoryRepository {

    /**
     * Die neuesten Nachrichten eines Raums, die neueste zuerst.
     *
     * <p>Bewusst DESC und nicht ASC: Mit ASC LIMIT käme man an die ältesten
     * Nachrichten des Raums, und alles Neue würde im Verlauf fehlen. Darum
     * holen wir die neuesten mit DESC und drehen die Liste danach in Java um.
     */
    private static final String LATEST_SQL = """
            SELECT id, room_id, sender_id, sender_name, content, sent_at
            FROM message
            WHERE room_id = ?
            ORDER BY sent_at DESC
            LIMIT ?
            """;

    private final JdbcTemplate jdbcTemplate;

    /**
     * Liefert die neuesten {@code limit} Nachrichten eines Raums, die älteste oben.
     *
     * <p>Die Seite zeigt den Verlauf von oben nach unten in zeitlicher
     * Reihenfolge (Spec 5.3). Deshalb wird die Liste aus der Abfrage am
     * Schluss umgedreht. Ein Raum ohne Nachrichten ergibt eine leere Liste.
     */
    public List<ChatMessage> findLatest(UUID roomId, int limit) {
        List<ChatMessage> newestFirst = jdbcTemplate.query(LATEST_SQL, this::toChatMessage, roomId, limit);
        Collections.reverse(newestFirst);
        return newestFirst;
    }

    /**
     * Macht aus einer Zeile der Tabelle eine ChatMessage.
     *
     * <p>sent_at wird als OffsetDateTime gelesen und erst danach in einen
     * Instant umgewandelt. OffsetDateTime ist seit JDBC 4.2 der Typ für
     * timestamptz. So gibt es keinen Umweg über java.sql.Timestamp, das für
     * vieles die Zeitzone der JVM benutzt. Zeitpunkt und Mikrosekunden
     * bleiben genau so, wie der batch-writer sie geschrieben hat.
     */
    private ChatMessage toChatMessage(ResultSet row, int rowNumber) throws SQLException {
        UUID id = row.getObject("id", UUID.class);
        UUID roomId = row.getObject("room_id", UUID.class);
        String senderId = row.getString("sender_id");
        String senderName = row.getString("sender_name");
        String content = row.getString("content");
        OffsetDateTime sentAtWithOffset = row.getObject("sent_at", OffsetDateTime.class);
        Instant sentAt = sentAtWithOffset.toInstant();
        return new ChatMessage(id, roomId, senderId, senderName, content, sentAt);
    }
}
