package ch.benedict.m321.chatservice.history;

import static org.assertj.core.api.Assertions.assertThat;

import ch.benedict.m321.chatservice.delivery.RoomChannel;
import ch.benedict.m321.chatservice.delivery.RoomChannels;
import ch.benedict.m321.chatservice.delivery.SseTestClient;
import ch.benedict.m321.chatservice.dto.AcceptedResponse;
import ch.benedict.m321.chatservice.dto.SendMessageRequest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Der chat-service ohne Datenbank: Er startet, /history antwortet schnell
 * mit 503, und der Live-Weg läuft trotzdem (Spec 3.4).
 *
 * <p>Die Datenbank-Adresse zeigt auf Port 1, auf dem nichts läuft. Jeder
 * Verbindungsversuch wird also sofort abgelehnt, so wie wenn der Container
 * postgres gestoppt ist.
 *
 * <p>Startet dieser Test nicht, wäre S5 aus Bewertung 2 kaputt: Der Live-Weg
 * hinge dann von einer Datenbank ab, die er gar nicht braucht.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:postgresql://localhost:1/chat")
@Testcontainers
class HistoryWithoutDatabaseIntegrationTest {

    /** So lange darf /history ohne Datenbank höchstens brauchen. */
    private static final long MAX_HISTORY_MILLIS = 5_000;

    /** So lange warten wir höchstens auf ein Ereignis beim Client. */
    private static final long MAX_WAIT_MILLIS = 10_000;

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbitMq = new RabbitMQContainer("rabbitmq:3.13-management");

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private RoomChannels roomChannels;

    /**
     * Die Anwendung ist gestartet, obwohl die Datenbank fehlt. Käme der
     * Kontext nicht hoch, würde Spring schon vor diesem Test abbrechen.
     */
    @Test
    void startsWithoutDatabase() {
        assertThat(port).isPositive();
    }

    /**
     * Ohne Datenbank kommt 503 mit «Verlauf nicht verfügbar.», und zwar
     * schnell. Ohne connection-timeout: 2000 in application.yml würde die
     * Seite hier 30 Sekunden auf den Verlauf warten.
     */
    @Test
    void answersHistoryWith503Quickly() {
        UUID roomId = UUID.randomUUID();

        long start = System.currentTimeMillis();
        ResponseEntity<String> response = restTemplate.getForEntity("/history?roomId=" + roomId, String.class);
        long durationMillis = System.currentTimeMillis() - start;

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).isEqualTo("Verlauf nicht verfügbar.");
        MediaType contentType = response.getHeaders().getContentType();
        assertThat(contentType.isCompatibleWith(MediaType.TEXT_PLAIN)).isTrue();
        assertThat(durationMillis).isLessThan(MAX_HISTORY_MILLIS);
    }

    /**
     * Der Live-Weg braucht keine Datenbank: Eine gesendete Nachricht kommt
     * über den Stream an.
     */
    @Test
    void deliversLiveWithoutDatabase() throws Exception {
        UUID roomId = UUID.randomUUID();
        String url = "http://localhost:" + port + "/stream?roomId=" + roomId;

        try (SseTestClient client = new SseTestClient(url, null)) {
            waitForSubscriber(roomId);

            AcceptedResponse accepted = sendMessage(roomId, "Ohne Datenbank");
            client.waitForEvents(1, MAX_WAIT_MILLIS);

            List<String> ids = client.ids();
            assertThat(ids).hasSize(1);
            String expectedId = accepted.id().toString();
            assertThat(ids.get(0)).isEqualTo(expectedId);
        }
    }

    /**
     * Wartet, bis der Server den Client im Raum eingetragen hat. Erst dann
     * darf der Test senden, sonst bekäme der Client die Nachricht nie.
     */
    private void waitForSubscriber(UUID roomId) throws InterruptedException {
        RoomChannel channel = roomChannels.channelFor(roomId);
        long deadline = System.currentTimeMillis() + MAX_WAIT_MILLIS;
        int count = channel.subscriberCount();
        while (count < 1 && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
            count = channel.subscriberCount();
        }
        assertThat(count).as("Client wurde nicht eingetragen").isEqualTo(1);
    }

    /** Schickt eine Nachricht über POST /messages, wie es ein echter Client tut. */
    private AcceptedResponse sendMessage(UUID roomId, String content) {
        SendMessageRequest request = new SendMessageRequest(roomId, "web-anna", "Anna", content);
        ResponseEntity<AcceptedResponse> response =
                restTemplate.postForEntity("/messages", request, AcceptedResponse.class);
        assertThat(response.getStatusCode().value()).isEqualTo(202);
        return response.getBody();
    }
}
