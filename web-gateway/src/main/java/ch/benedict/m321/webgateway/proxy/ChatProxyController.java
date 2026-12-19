package ch.benedict.m321.webgateway.proxy;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
 * Reicht Senden und Verlauf der Chat-Oberfläche an den chat-service weiter.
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
