package ch.benedict.m321.webgateway.proxy;

import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * Reicht Senden, Stream und Verlauf der Chat-Oberfläche an den chat-service weiter.
 *
 * <p><b>Warum es diesen Umweg gibt.</b> Der Browser erreicht nur das Gateway
 * auf localhost:8080. Der chat-service hat keinen offenen Port. Weil Seite und
 * /api/… vom selben Gateway kommen, haben sie dieselbe Origin, und der Browser
 * prüft keinen CORS-Header (Spec 2).
 *
 * <p><b>Warum der Proxy nichts verändert.</b> Status, Content-Type und Körper
 * des chat-service gehen unverändert an den Browser, auch bei 400 und 503.
 * Die Seite entscheidet anhand des Status, welchen Text sie zeigt (Spec 5.8).
 */
@RestController
@Slf4j
public class ChatProxyController {

    /**
     * So lange darf der Aufbau der Verbindung zum chat-service höchstens dauern.
     * Das gilt nur für den Aufbau, nicht für das Lesen. Der Stream aus
     * Schritt 5 darf beliebig lange offen bleiben.
     */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);

    private final RestClient restClient;

    /**
     * Baut den Client für den Weg zum chat-service.
     *
     * <p>Fehlerstatus werden nicht als Ausnahme behandelt, gleich wie beim
     * Keycloak-Proxy: Meldet der chat-service 400 oder 503, ist das eine
     * gültige Antwort für den Browser und kein Fehler des Gateways. Der
     * Prüfer muss dafür auf Fehler zutreffen und dann nichts tun.
     *
     * <p>Der Client wird hier gebaut und nicht als eigene Bean, weil nur
     * dieser Controller ihn braucht.
     */
    public ChatProxyController(@Value("${chat-service.url}") String chatServiceUrl) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);

        this.restClient = RestClient.builder()
                .baseUrl(chatServiceUrl)
                .requestFactory(requestFactory)
                .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {
                    // Absichtlich leer: der Status wird weitergereicht,
                    // nicht behandelt.
                })
                .build();
    }

    /**
     * POST /api/messages geht an POST /messages (Spec 3.2).
     *
     * <p>Der Körper wird als Bytes weitergegeben und nicht als Objekt gelesen.
     * So prüft allein der chat-service, ob die Nachricht gültig ist, und das
     * Gateway muss den Vertrag nicht kennen.
     */
    @PostMapping("/api/messages")
    public ResponseEntity<byte[]> sendMessage(@RequestBody byte[] body,
                                              @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType) {
        log.debug("Forwarding message to chat-service");

        RestClient.RequestBodySpec request = restClient.post().uri("/messages");
        if (contentType != null) {
            request = request.header(HttpHeaders.CONTENT_TYPE, contentType);
        }
        ResponseEntity<byte[]> chatServiceResponse = request.body(body).retrieve().toEntity(byte[].class);

        return copyResponse(chatServiceResponse);
    }

    /**
     * GET /api/history geht an GET /history (Spec 3.4).
     *
     * <p>roomId ist eine UUID. Eine ungültige roomId beantwortet Spring deshalb
     * selbst mit 400, ohne den chat-service zu fragen. Damit dieser 400 beim
     * Browser ankommt und nicht als 401, ist /error in SecurityConfig frei.
     */
    @GetMapping("/api/history")
    public ResponseEntity<byte[]> history(@RequestParam UUID roomId,
                                          @RequestParam(defaultValue = "50") int limit) {
        log.debug("Forwarding history request for room {} to chat-service", roomId);

        ResponseEntity<byte[]> chatServiceResponse = restClient.get()
                .uri("/history?roomId={roomId}&limit={limit}", roomId, limit)
                .retrieve()
                .toEntity(byte[].class);

        return copyResponse(chatServiceResponse);
    }

    /**
     * GET /api/stream geht an GET /stream und wird Zeile für Zeile weitergereicht (Spec 3.3).
     *
     * <p>Die Methode gibt nichts zurück, sondern schreibt selbst in die Antwort.
     * So kann sie jede Zeile sofort an den Browser schicken, statt auf das Ende
     * zu warten. Ein SSE-Stream endet nie.
     *
     * <p>Schickt der Browser nach einer Unterbrechung Last-Event-ID mit, geht
     * die Kopfzeile unverändert an den chat-service. Nur so weiss er, ab welcher
     * Stelle er nachliefern soll (Spec Live-Zustellung 3.6).
     *
     * <p><b>Warum exchange und nicht retrieve().body(…).</b> retrieve().body(…)
     * liest zuerst die ganze Antwort, und ein SSE-Stream endet nie. Bei
     * exchange bekommt man den Datenstrom der Antwort. Alles muss innerhalb
     * von exchange passieren, weil RestClient die Verbindung zum chat-service
     * schliesst, sobald exchange zurückkehrt.
     *
     * <p>Erreicht das Gateway den chat-service nicht, wirft exchange eine
     * ResourceAccessException, bevor etwas geschrieben wurde. Dann antwortet
     * handleChatServiceNotReachable mit 502.
     */
    @GetMapping("/api/stream")
    public void stream(@RequestParam UUID roomId,
                       @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId,
                       HttpServletResponse browserResponse) {
        log.debug("Forwarding stream for room {} with Last-Event-ID {}", roomId, lastEventId);

        RestClient.RequestHeadersSpec<?> request = restClient.get()
                .uri("/stream?roomId={roomId}", roomId)
                .accept(MediaType.TEXT_EVENT_STREAM);
        if (lastEventId != null) {
            request = request.header("Last-Event-ID", lastEventId);
        }

        request.exchange((clientRequest, chatServiceResponse) -> {
            forwardStream(roomId, chatServiceResponse, browserResponse);
            return null;
        });
    }

    /**
     * Antwortet mit 502, wenn das Gateway den chat-service nicht erreicht.
     *
     * <p>Diese Ausnahme kommt, wenn die Verbindung abgelehnt wird oder der Name
     * «chat-service» nicht auflösbar ist, also wenn der chat-service gestoppt
     * ist oder noch startet (S7). Ohne diese Methode käme ein 500, und die Seite
     * könnte diesen Fall nicht von anderen Fehlern unterscheiden.
     *
     * <p>Die Methode steht in diesem Controller und nicht in einem globalen
     * {@code @RestControllerAdvice}. Ein globaler Handler würde auch eine
     * ResourceAccessException aus dem KeycloakProxyController fangen, und bei
     * einem Keycloak-Fehler stünde dann «Chat-Dienst nicht erreichbar.».
     */
    @ExceptionHandler(ResourceAccessException.class)
    public ResponseEntity<String> handleChatServiceNotReachable(ResourceAccessException exception) {
        log.warn("chat-service not reachable: {}", exception.getMessage());

        String body = "Chat-Dienst nicht erreichbar.";
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .contentType(MediaType.TEXT_PLAIN)
                .body(body);
    }

    /**
     * Gibt die Antwort des chat-service an den Browser weiter, während sie ankommt.
     *
     * <p>Ist der Status nicht 200, zum Beispiel 400 bei einer ungültigen roomId,
     * gehen Status, Content-Type und Körper unverändert weiter, und es gibt
     * keinen Stream.
     *
     * <p>Sonst gehen die Kopfzeilen sofort an den Browser, noch bevor die erste
     * Nachricht kommt. Erst dann meldet EventSource «onopen», und die Seite lädt
     * den Verlauf (Spec 5.6). Danach wird jede Zeile mit flush() einzeln
     * weitergeschickt. Ohne flush() bliebe sie im Puffer von Tomcat liegen.
     *
     * <p>Komprimiert wird nichts: Spring Boot komprimiert Antworten nur, wenn
     * server.compression.enabled gesetzt ist, und das ist es im Gateway nicht.
     */
    private void forwardStream(UUID roomId, ClientHttpResponse chatServiceResponse,
                               HttpServletResponse browserResponse) throws IOException {
        HttpStatusCode status = chatServiceResponse.getStatusCode();
        if (status.value() != HttpStatus.OK.value()) {
            copyErrorResponse(chatServiceResponse, browserResponse);
            return;
        }

        browserResponse.setStatus(HttpStatus.OK.value());
        browserResponse.setContentType("text/event-stream;charset=UTF-8");
        browserResponse.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache");
        browserResponse.flushBuffer();

        copyLines(roomId, chatServiceResponse, browserResponse);
    }

    /**
     * Liest den Stream des chat-service Zeile für Zeile und schreibt jede Zeile
     * sofort an den Browser.
     *
     * <p>Zwei Fälle beenden das mit einer IOException, und in beiden endet die
     * Antwort an den Browser normal, ohne Ausnahme nach aussen:
     *
     * <ul>
     *   <li><b>Der chat-service bricht ab</b>, zum Beispiel weil er gestoppt
     *       wird (S5). Die Antwort an den Browser läuft dann schon. Würde die
     *       Ausnahme bis zu handleChatServiceNotReachable fliegen, schriebe er
     *       seinen 502-Text mitten in den laufenden Stream. Mit einem normalen
     *       Ende verbindet sich EventSource von selbst neu (Spec 5.6, Fall 1).</li>
     *   <li><b>Der Browser trennt.</b> Dann scheitert das nächste Schreiben.
     *       Wir hören auf zu lesen, und exchange schliesst danach auch die
     *       Verbindung zum chat-service.</li>
     * </ul>
     */
    private void copyLines(UUID roomId, ClientHttpResponse chatServiceResponse,
                           HttpServletResponse browserResponse) throws IOException {
        InputStream chatServiceBody = chatServiceResponse.getBody();
        InputStreamReader streamReader = new InputStreamReader(chatServiceBody, StandardCharsets.UTF_8);
        BufferedReader reader = new BufferedReader(streamReader);
        OutputStream browserBody = browserResponse.getOutputStream();

        try {
            String line = reader.readLine();
            while (line != null) {
                String lineWithEnd = line + "\n";
                byte[] bytes = lineWithEnd.getBytes(StandardCharsets.UTF_8);
                browserBody.write(bytes);
                browserBody.flush();
                line = reader.readLine();
            }
            log.debug("chat-service ended the stream for room {}", roomId);
        } catch (IOException exception) {
            log.debug("Stream for room {} ended: {}", roomId, exception.getMessage());
        }
    }

    /**
     * Gibt eine Antwort ohne Stream weiter, zum Beispiel 400 vom chat-service.
     * Status, Content-Type und Körper bleiben unverändert.
     */
    private void copyErrorResponse(ClientHttpResponse chatServiceResponse,
                                   HttpServletResponse browserResponse) throws IOException {
        HttpStatusCode status = chatServiceResponse.getStatusCode();
        MediaType contentType = chatServiceResponse.getHeaders().getContentType();
        byte[] body = chatServiceResponse.getBody().readAllBytes();

        browserResponse.setStatus(status.value());
        if (contentType != null) {
            browserResponse.setContentType(contentType.toString());
        }
        OutputStream browserBody = browserResponse.getOutputStream();
        browserBody.write(body);
    }

    /**
     * Übernimmt Status, Content-Type und Körper der Antwort des chat-service.
     *
     * <p>Andere Kopfzeilen bleiben bewusst zurück. Sie gelten für die
     * Verbindung zum chat-service und nicht für die zum Browser.
     */
    private ResponseEntity<byte[]> copyResponse(ResponseEntity<byte[]> chatServiceResponse) {
        HttpHeaders headers = new HttpHeaders();
        MediaType contentType = chatServiceResponse.getHeaders().getContentType();
        if (contentType != null) {
            headers.setContentType(contentType);
        }

        HttpStatusCode status = chatServiceResponse.getStatusCode();
        byte[] body = chatServiceResponse.getBody();
        return new ResponseEntity<>(body, headers, status);
    }
}
