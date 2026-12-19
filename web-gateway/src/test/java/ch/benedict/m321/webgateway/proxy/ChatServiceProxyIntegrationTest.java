package ch.benedict.m321.webgateway.proxy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Prüft die Weiterleitung von Senden und Verlauf an den chat-service (Spec 3.2, 3.4, 3.7).
 *
 * <p>Statt des echten chat-service läuft die Attrappe {@link FakeChatService}.
 * Getestet wird, ob das Gateway Anfrage und Antwort unverändert durchreicht und
 * mit 502 antwortet, wenn der chat-service fehlt.
 *
 * <p>Mit echtem Port und ohne Token, also genau so, wie der Browser fragt. Nur
 * so zeigt der Test mit roomId=abc, dass ein 400 des Gateways nicht als 401
 * ankommt.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ChatServiceProxyIntegrationTest {

    private static final String ROOM_ID = "9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061";

    private static final String MESSAGE_JSON =
            "{\"roomId\":\"" + ROOM_ID + "\",\"senderId\":\"web-1\",\"senderName\":\"Anna\",\"content\":\"Grüsse\"}";

    private static FakeChatService fakeChatService;

    @Autowired
    private TestRestTemplate restTemplate;

    @BeforeAll
    static void startFakeChatService() throws IOException {
        fakeChatService = FakeChatService.start();
    }

    @AfterAll
    static void stopFakeChatService() {
        fakeChatService.stop();
    }

    /**
     * Sagt dem Gateway, wo die Attrappe horcht. Der Port steht erst fest, wenn
     * sie läuft. Darum geht das nicht über die application.yml.
     */
    @DynamicPropertySource
    static void chatServiceUrl(DynamicPropertyRegistry registry) {
        registry.add("chat-service.url", () -> fakeChatService.url());
    }

    @BeforeEach
    void resetFakeChatService() {
        fakeChatService.reset();
    }

    /**
     * Der Körper kommt Zeichen für Zeichen beim chat-service an, und seine
     * Antwort 202 mit JSON kommt genau so beim Browser an. Der Umlaut zeigt,
     * dass UTF-8 in beide Richtungen durchgeht.
     */
    @Test
    void forwardsMessageAndReturnsAnswerUnchanged() {
        String acceptedJson = "{\"id\":\"0b3c2f5a-1111-4a2b-8c3d-4e5f60718293\",\"sentAt\":\"2026-12-18T09:15:30.123456Z\"}";
        fakeChatService.respondTo("/messages", 202, "application/json", acceptedJson);

        ResponseEntity<String> response = postMessage(MESSAGE_JSON);

        assertThat(response.getStatusCode().value()).isEqualTo(202);
        assertThat(response.getBody()).isEqualTo(acceptedJson);
        MediaType contentType = response.getHeaders().getContentType();
        assertThat(contentType.isCompatibleWith(MediaType.APPLICATION_JSON)).isTrue();

        List<FakeChatService.ReceivedRequest> received = fakeChatService.receivedRequests();
        assertThat(received).hasSize(1);
        FakeChatService.ReceivedRequest request = received.get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/messages");
        assertThat(request.body()).isEqualTo(MESSAGE_JSON);
        assertThat(request.contentType()).startsWith("application/json");
    }

    /** Ein 400 des chat-service ist eine gültige Antwort und kommt als 400 an. */
    @Test
    void passesThrough400() {
        fakeChatService.respondTo("/messages", 400, "application/json", "{\"error\":\"content leer\"}");

        ResponseEntity<String> response = postMessage(MESSAGE_JSON);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
    }

    /**
     * Ein 503 des chat-service (Broker weg) kommt mit Status und Text an. Die
     * Seite zeigt dann ihren eigenen Text für 503 (Spec 5.8).
     */
    @Test
    void passesThrough503WithText() {
        String brokerText = "Nachricht nicht gesendet: der Broker ist nicht erreichbar.";
        fakeChatService.respondTo("/messages", 503, "text/plain;charset=UTF-8", brokerText);

        ResponseEntity<String> response = postMessage(MESSAGE_JSON);

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).isEqualTo(brokerText);
    }

    /** roomId und limit kommen beim chat-service an, sein JSON kommt unverändert zurück. */
    @Test
    void forwardsHistoryWithRoomIdAndLimit() {
        String historyJson = "[{\"id\":\"0b3c2f5a-1111-4a2b-8c3d-4e5f60718293\",\"content\":\"Hallo Welt\"}]";
        fakeChatService.respondTo("/history", 200, "application/json", historyJson);

        ResponseEntity<String> response = restTemplate.getForEntity(
                "/api/history?roomId=" + ROOM_ID + "&limit=50", String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo(historyJson);

        List<FakeChatService.ReceivedRequest> received = fakeChatService.receivedRequests();
        assertThat(received).hasSize(1);
        FakeChatService.ReceivedRequest request = received.get(0);
        assertThat(request.path()).isEqualTo("/history");
        assertThat(request.query()).isEqualTo("roomId=" + ROOM_ID + "&limit=50");
    }

    /**
     * Ist der chat-service gestoppt, antworten Senden und Verlauf mit 502 und
     * «Chat-Dienst nicht erreichbar.» (S7). Danach startet die Attrappe auf
     * demselben Port neu, damit die anderen Tests sie wieder erreichen.
     */
    @Test
    void answers502WhenChatServiceIsStopped() throws IOException {
        int port = fakeChatService.port();
        fakeChatService.stop();
        try {
            ResponseEntity<String> sendResponse = postMessage(MESSAGE_JSON);
            ResponseEntity<String> historyResponse = restTemplate.getForEntity(
                    "/api/history?roomId=" + ROOM_ID, String.class);

            assertIs502WithText(sendResponse);
            assertIs502WithText(historyResponse);
        } finally {
            fakeChatService = FakeChatService.start(port);
        }
    }

    /**
     * Eine ungültige roomId beantwortet das Gateway selbst mit 400, ohne Token
     * und ohne den chat-service zu fragen. Ohne die Freigabe von /error in
     * SecurityConfig käme hier 401.
     */
    @Test
    void rejectsInvalidRoomIdWith400WithoutAskingChatService() {
        ResponseEntity<String> response = restTemplate.getForEntity("/api/history?roomId=abc", String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        List<FakeChatService.ReceivedRequest> received = fakeChatService.receivedRequests();
        assertThat(received).isEmpty();
    }

    /** Schickt eine Nachricht so an das Gateway, wie die Seite es tut: JSON, ohne Token. */
    private ResponseEntity<String> postMessage(String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<String> request = new HttpEntity<>(json, headers);
        return restTemplate.postForEntity("/api/messages", request, String.class);
    }

    /** Prüft die Antwort des Gateways, wenn der chat-service fehlt: 502, text/plain, fester Text. */
    private void assertIs502WithText(ResponseEntity<String> response) {
        assertThat(response.getStatusCode().value()).isEqualTo(502);
        MediaType contentType = response.getHeaders().getContentType();
        assertThat(contentType.isCompatibleWith(MediaType.TEXT_PLAIN)).isTrue();
        assertThat(response.getBody()).isEqualTo("Chat-Dienst nicht erreichbar.");
    }
}
