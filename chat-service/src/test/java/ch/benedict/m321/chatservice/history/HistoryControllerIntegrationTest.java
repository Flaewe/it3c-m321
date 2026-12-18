package ch.benedict.m321.chatservice.history;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Prüft GET /history über echtes HTTP gegen eine echte PostgreSQL (Spec 3.4).
 *
 * <p>Die Daten werden hier wirklich geschrieben und nicht zurückgerollt.
 * Der HTTP-Aufruf läuft in einem anderen Thread mit einer eigenen
 * Verbindung zur Datenbank. Zeilen aus einer noch offenen Test-Transaktion
 * würde er nicht sehen.
 *
 * <p>RabbitMQ läuft mit, obwohl /history ihn nicht braucht. Ohne Broker wäre
 * das Log voller Fehlversuche beim Verbinden, und ein echter Fehler wäre
 * darin schwer zu finden.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class HistoryControllerIntegrationTest {

    /**
     * Die Tabelle wie beim batch-writer (Spec batch-writer 4.1). IF NOT EXISTS,
     * weil sie beim ersten Test angelegt wird und danach bestehen bleibt.
     */
    private static final String CREATE_TABLE_SQL = """
            CREATE TABLE IF NOT EXISTS message (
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

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbitMq = new RabbitMQContainer("rabbitmq:3.13-management");

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    /**
     * Sorgt dafür, dass die Tabelle da und leer ist. Weil nichts
     * zurückgerollt wird, leert TRUNCATE die Zeilen des vorherigen Tests.
     */
    @BeforeEach
    void prepareEmptyTable() {
        jdbcTemplate.execute(CREATE_TABLE_SQL);
        jdbcTemplate.execute("TRUNCATE TABLE message");
    }

    /**
     * Der Normalfall aus Spec 3.4: drei Nachrichten, die älteste oben, jede
     * mit genau den sechs Feldern des Vertrags und sentAt mit Mikrosekunden.
     */
    @Test
    void returnsMessagesOldestFirstWithTheSixContractFields() throws Exception {
        UUID roomA = UUID.randomUUID();
        insertMessage(roomA, "erste", Instant.parse("2026-12-18T09:15:30.123456Z"));
        insertMessage(roomA, "zweite", Instant.parse("2026-12-18T09:16:00Z"));
        insertMessage(roomA, "dritte", Instant.parse("2026-12-18T09:17:00Z"));

        ResponseEntity<String> response = restTemplate.getForEntity("/history?roomId=" + roomA, String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        JsonNode array = objectMapper.readTree(response.getBody());
        assertThat(array.isArray()).isTrue();
        assertThat(array.size()).isEqualTo(3);

        JsonNode first = array.get(0);
        JsonNode last = array.get(2);
        assertThat(first.get("content").asText()).isEqualTo("erste");
        assertThat(last.get("content").asText()).isEqualTo("dritte");
        assertThat(first.get("sentAt").asText()).isEqualTo("2026-12-18T09:15:30.123456Z");

        for (JsonNode entry : array) {
            List<String> fieldNames = fieldNamesOf(entry);
            assertThat(fieldNames).containsExactlyInAnyOrder(
                    "id", "roomId", "senderId", "senderName", "content", "sentAt");
        }
    }

    /**
     * Ein Raum, den die Datenbank nicht kennt, ist kein Fehler (Spec 3.4).
     */
    @Test
    void returnsEmptyArrayForUnknownRoom() {
        UUID unknownRoom = UUID.randomUUID();

        ResponseEntity<String> response = restTemplate.getForEntity("/history?roomId=" + unknownRoom, String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo("[]");
    }

    /**
     * Eine roomId, die keine UUID ist, beantwortet Spring selbst mit 400,
     * gleich wie beim Stream.
     */
    @Test
    void rejectsInvalidRoomIdWith400() {
        ResponseEntity<String> response = restTemplate.getForEntity("/history?roomId=abc", String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
    }

    /** Schreibt eine Nachricht direkt in die Tabelle, so wie es der batch-writer tun würde. */
    private void insertMessage(UUID roomId, String content, Instant sentAt) {
        UUID id = UUID.randomUUID();
        OffsetDateTime sentAtUtc = sentAt.atOffset(ZoneOffset.UTC);
        jdbcTemplate.update(INSERT_SQL, id, roomId, "web-anna", "Anna", content, sentAtUtc);
    }

    /** Sammelt die Namen aller Felder eines JSON-Objekts in einer Liste. */
    private List<String> fieldNamesOf(JsonNode entry) {
        List<String> fieldNames = new ArrayList<>();
        Iterator<String> iterator = entry.fieldNames();
        while (iterator.hasNext()) {
            String fieldName = iterator.next();
            fieldNames.add(fieldName);
        }
        return fieldNames;
    }
}
