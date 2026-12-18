package ch.benedict.m321.chatservice.history;

import static org.assertj.core.api.Assertions.assertThat;

import ch.benedict.m321.chatservice.dto.ChatMessage;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Prüft das Lesen des Verlaufs gegen eine echte PostgreSQL.
 *
 * <p>{@code @JdbcTest} startet nur den Datenbank-Teil von Spring, ohne
 * RabbitMQ und ohne Web-Server. {@code replace = NONE} sagt Spring, dass es
 * die Testcontainers-Datenbank verwenden soll und keine im Arbeitsspeicher.
 *
 * <p>Jeder Test läuft in einer Transaktion, die Spring am Ende zurückrollt.
 * Darum legt {@link #createTable()} die Tabelle vor jedem Test neu an, und
 * jeder Test beginnt mit einer leeren Tabelle.
 */
@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(MessageHistoryRepository.class)
@Testcontainers
class MessageHistoryRepositoryIntegrationTest {

    /**
     * Die Tabelle genau so, wie der batch-writer sie anlegt (Spec batch-writer 4.1).
     * Der chat-service hat keine Migration, darum steht sie hier im Test.
     */
    private static final String CREATE_TABLE_SQL = """
            CREATE TABLE message (
                id          uuid         PRIMARY KEY,
                room_id     uuid         NOT NULL,
                sender_id   varchar(255) NOT NULL,
                sender_name varchar(255) NOT NULL,
                content     text         NOT NULL,
                sent_at     timestamptz  NOT NULL
            )
            """;

    private static final String INSERT_SQL = """
            INSERT INTO message (id, room_id, sender_id, sender_name, content, sent_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """;

    /** Ein fester Startzeitpunkt, damit die Reihenfolge im Test eindeutig ist. */
    private static final Instant START = Instant.parse("2026-12-18T09:00:00Z");

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private MessageHistoryRepository messageHistoryRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * Legt die Tabelle vor jedem Test an. Das Zurückrollen am Testende
     * entfernt sie wieder, weil PostgreSQL auch CREATE TABLE zurückrollt.
     */
    @BeforeEach
    void createTable() {
        jdbcTemplate.execute(CREATE_TABLE_SQL);
    }

    /**
     * Der Kern von Spec 3.4: von 60 Nachrichten kommen die neuesten 50,
     * und zwar mit der ältesten davon oben.
     */
    @Test
    void returnsNewestFiftyWithOldestOnTop() {
        UUID roomA = UUID.randomUUID();
        for (int i = 1; i <= 60; i++) {
            Instant sentAt = START.plusSeconds(i);
            insertMessage(roomA, "Nachricht " + i, sentAt);
        }

        List<ChatMessage> history = messageHistoryRepository.findLatest(roomA, 50);

        assertThat(history).hasSize(50);
        ChatMessage first = history.get(0);
        ChatMessage last = history.get(49);
        assertThat(first.content()).isEqualTo("Nachricht 11");
        assertThat(last.content()).isEqualTo("Nachricht 60");
        for (int i = 1; i < history.size(); i++) {
            Instant previous = history.get(i - 1).sentAt();
            Instant current = history.get(i).sentAt();
            assertThat(current).isAfter(previous);
        }
    }

    /**
     * Nachrichten eines anderen Raums dürfen im Verlauf nicht auftauchen.
     */
    @Test
    void ignoresMessagesOfOtherRooms() {
        UUID roomA = UUID.randomUUID();
        UUID roomB = UUID.randomUUID();
        insertMessage(roomA, "A1", START.plusSeconds(1));
        insertMessage(roomA, "A2", START.plusSeconds(2));
        insertMessage(roomB, "B1", START.plusSeconds(3));
        insertMessage(roomB, "B2", START.plusSeconds(4));
        insertMessage(roomB, "B3", START.plusSeconds(5));

        List<ChatMessage> history = messageHistoryRepository.findLatest(roomA, 50);

        assertThat(history).extracting(ChatMessage::content).containsExactly("A1", "A2");
    }

    /**
     * Ein Raum ohne Nachrichten ist kein Fehler, sondern ein leerer Verlauf.
     */
    @Test
    void returnsEmptyListForRoomWithoutMessages() {
        UUID emptyRoom = UUID.randomUUID();

        List<ChatMessage> history = messageHistoryRepository.findLatest(emptyRoom, 50);

        assertThat(history).isEmpty();
    }

    /**
     * Der Zeitpunkt kommt mit allen sechs Stellen nach dem Komma zurück.
     * Sonst würde die Seite Nachrichten mit fast gleicher Zeit falsch sortieren.
     */
    @Test
    void keepsMicroseconds() {
        UUID roomA = UUID.randomUUID();
        Instant sentAt = Instant.parse("2026-12-18T09:15:30.123456Z");
        insertMessage(roomA, "genau", sentAt);

        List<ChatMessage> history = messageHistoryRepository.findLatest(roomA, 50);

        ChatMessage message = history.get(0);
        assertThat(message.sentAt()).isEqualTo(sentAt);
    }

    /**
     * Schreibt eine Nachricht direkt in die Tabelle, so wie es der batch-writer tun würde.
     */
    private void insertMessage(UUID roomId, String content, Instant sentAt) {
        UUID id = UUID.randomUUID();
        OffsetDateTime sentAtUtc = sentAt.atOffset(ZoneOffset.UTC);
        jdbcTemplate.update(INSERT_SQL, id, roomId, "sender-1", "Anna", content, sentAtUtc);
    }
}
