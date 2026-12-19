package ch.benedict.m321.webgateway.proxy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Prüft, wie das Gateway den Stream des chat-service weiterreicht (Spec 3.3).
 *
 * <p>Statt des echten chat-service hält die Attrappe {@link FakeChatService}
 * einen Stream offen und schreibt Ereignisse dann, wenn der Test es sagt. So
 * sieht man, ob ein Ereignis sofort ankommt oder im Gateway hängen bleibt.
 *
 * <p>Gelesen wird mit einem echten HTTP-Client und ohne Token, so wie der
 * Browser es mit EventSource tut.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StreamProxyIntegrationTest {

    private static final String ROOM_ID = "9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061";

    /** So schnell muss ein Ereignis beim Client sein (S3 verlangt höchstens 2 Sekunden). */
    private static final long MAX_EVENT_MILLIS = 2_000;

    /** So lange warten wir höchstens auf eine Antwort oder das Ende eines Streams. */
    private static final long MAX_WAIT_MILLIS = 5_000;

    private static final String EVENT_ID = "0b3c2f5a-1111-4a2b-8c3d-4e5f60718293";

    private static final String EVENT_DATA =
            "{\"id\":\"" + EVENT_ID + "\",\"roomId\":\"" + ROOM_ID + "\",\"content\":\"Grüsse aus Zürich\"}";

    private static FakeChatService fakeChatService;

    @LocalServerPort
    private int port;

    @BeforeAll
    static void startFakeChatService() throws IOException {
        fakeChatService = FakeChatService.start();
    }

    @AfterAll
    static void stopFakeChatService() {
        fakeChatService.stop();
    }

    /** Sagt dem Gateway, wo die Attrappe horcht. Der Port steht erst zur Laufzeit fest. */
    @DynamicPropertySource
    static void chatServiceUrl(DynamicPropertyRegistry registry) {
        registry.add("chat-service.url", () -> fakeChatService.url());
    }

    @BeforeEach
    void resetFakeChatService() {
        fakeChatService.reset();
    }

    /**
     * Das wichtigste: Ein Ereignis kommt beim Client an, während der Stream
     * noch offen ist. Mit retrieve().body(…) statt exchange käme hier nichts
     * an, weil das Gateway auf das Ende des Streams warten würde.
     */
    @Test
    void passesEventThroughWhileStreamIsOpen() throws Exception {
        fakeChatService.enableStream();

        try (SseTestClient client = connect(null)) {
            boolean open = fakeChatService.waitForOpenStream(MAX_WAIT_MILLIS);
            assertThat(open).as("Das Gateway hat den Stream nicht geöffnet").isTrue();

            fakeChatService.sendEvent(EVENT_ID, EVENT_DATA);
            client.waitForEvents(1, MAX_EVENT_MILLIS);

            List<String> ids = client.ids();
            List<String> data = client.data();
            assertThat(ids).containsExactly(EVENT_ID);
            assertThat(data).containsExactly(EVENT_DATA);
            assertThat(client.endedNormally()).as("Der Stream ist schon zu").isFalse();
        }
    }

    /**
     * Die Antwort ist ein Event-Stream, und ihre Kopfzeilen kommen sofort, noch
     * bevor es eine Nachricht gibt. Erst mit den Kopfzeilen meldet EventSource
     * «onopen», und die Seite lädt den Verlauf (Spec 5.6).
     */
    @Test
    void sendsEventStreamHeadersBeforeTheFirstEvent() throws Exception {
        fakeChatService.enableStream();

        try (SseTestClient client = connect(null)) {
            client.waitForResponse(MAX_EVENT_MILLIS);

            assertThat(client.statusCode()).isEqualTo(200);
            assertThat(client.contentType()).startsWith("text/event-stream");
            assertThat(client.ids()).isEmpty();
        }
    }

    /**
     * Last-Event-ID geht unverändert an den chat-service. Ohne die Kopfzeile
     * vom Browser schickt auch das Gateway keine.
     */
    @Test
    void forwardsLastEventIdOnlyWhenTheBrowserSendsIt() throws Exception {
        fakeChatService.enableStream();
        try (SseTestClient client = connect("abc")) {
            boolean open = fakeChatService.waitForOpenStream(MAX_WAIT_MILLIS);
            assertThat(open).isTrue();

            List<FakeChatService.ReceivedRequest> received = fakeChatService.receivedRequests();
            FakeChatService.ReceivedRequest withHeader = received.get(0);
            assertThat(withHeader.lastEventId()).isEqualTo("abc");
        }

        fakeChatService.reset();
        fakeChatService.enableStream();
        try (SseTestClient client = connect(null)) {
            boolean open = fakeChatService.waitForOpenStream(MAX_WAIT_MILLIS);
            assertThat(open).isTrue();

            List<FakeChatService.ReceivedRequest> received = fakeChatService.receivedRequests();
            FakeChatService.ReceivedRequest withoutHeader = received.get(0);
            assertThat(withoutHeader.lastEventId()).isNull();
        }
    }

    /** Ein 400 des chat-service kommt als 400 an und nicht als Stream. */
    @Test
    void passesThrough400() throws Exception {
        fakeChatService.respondTo("/stream", 400, "application/json", "{\"error\":\"roomId\"}");

        try (SseTestClient client = connect(null)) {
            client.waitForResponse(MAX_WAIT_MILLIS);

            assertThat(client.statusCode()).isEqualTo(400);
        }
    }

    /**
     * Ist der chat-service gestoppt, kommt 502 mit text/plain und nicht
     * text/event-stream. Genau daran merkt EventSource, dass es aufgeben muss,
     * und die Seite öffnet nach 2 Sekunden selbst ein neues (Spec 5.6, Fall 2).
     */
    @Test
    void answers502WhenChatServiceIsStopped() throws Exception {
        int fakePort = fakeChatService.port();
        fakeChatService.stop();
        try (SseTestClient client = connect(null)) {
            client.waitForEnd(MAX_WAIT_MILLIS);

            assertThat(client.statusCode()).isEqualTo(502);
            assertThat(client.contentType()).startsWith("text/plain");
            assertThat(client.lines()).containsExactly("Chat-Dienst nicht erreichbar.");
        } finally {
            fakeChatService = FakeChatService.start(fakePort);
        }
    }

    /**
     * Bricht der chat-service mitten im Stream ab (S5), endet die Antwort an
     * den Browser normal. Es steht kein 502-Text im Stream, weil die Antwort
     * schon lief. Mit dem normalen Ende verbindet sich EventSource von selbst
     * neu (Spec 5.6, Fall 1).
     */
    @Test
    void endsNormallyWhenChatServiceBreaksOffDuringTheStream() throws Exception {
        int fakePort = fakeChatService.port();
        fakeChatService.enableStream();
        try (SseTestClient client = connect(null)) {
            boolean open = fakeChatService.waitForOpenStream(MAX_WAIT_MILLIS);
            assertThat(open).isTrue();
            fakeChatService.sendEvent(EVENT_ID, EVENT_DATA);
            client.waitForEvents(1, MAX_EVENT_MILLIS);

            fakeChatService.stop();
            client.waitForEnd(MAX_WAIT_MILLIS);

            assertThat(client.ids()).containsExactly(EVENT_ID);
            assertThat(client.endedNormally()).as("Der Stream ist abgebrochen statt sauber zu enden").isTrue();
            assertThat(client.lines()).doesNotContain("Chat-Dienst nicht erreichbar.");
        } finally {
            fakeChatService = FakeChatService.start(fakePort);
        }
    }

    /**
     * Kein Zeitlimit: Zwischen zwei Ereignissen liegen 35 Sekunden, und beide
     * kommen an.
     *
     * <p>Der Test dauert bewusst so lange. Das Zeitlimit von Spring für lange
     * Antworten liegt bei etwa 30 Sekunden (Bewertung 2). Zudem schützt er
     * gegen ein Read-Timeout am RestClient, das den Stream nach einer Pause
     * ohne Nachrichten abbrechen würde.
     */
    @Test
    void keepsTheStreamOpenForMoreThanThirtySeconds() throws Exception {
        fakeChatService.enableStream();

        try (SseTestClient client = connect(null)) {
            boolean open = fakeChatService.waitForOpenStream(MAX_WAIT_MILLIS);
            assertThat(open).isTrue();
            fakeChatService.sendEvent("erste", "eins");
            client.waitForEvents(1, MAX_EVENT_MILLIS);

            Thread.sleep(35_000);

            fakeChatService.sendEvent("zweite", "zwei");
            client.waitForEvents(2, MAX_EVENT_MILLIS);

            assertThat(client.ids()).containsExactly("erste", "zweite");
        }
    }

    /** Verbindet einen Test-Client mit dem Stream des Gateways. */
    private SseTestClient connect(String lastEventId) {
        String url = "http://localhost:" + port + "/api/stream?roomId=" + ROOM_ID;
        return new SseTestClient(url, lastEventId);
    }
}
