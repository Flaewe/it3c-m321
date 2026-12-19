package ch.benedict.m321.webgateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * Prüft, welche Pfade der Chat-Oberfläche ohne Token durchgehen (Spec 3.7).
 *
 * <p>Bewusst mit einem echten Port und echten HTTP-Aufrufen und nicht mit
 * MockMvc. Antwortet das Gateway selbst mit einem Fehler, leitet Tomcat
 * intern auf /error weiter. MockMvc macht diese Weiterleitung nicht, und
 * ein geschütztes /error würde dort nie auffallen.
 *
 * <p>Der chat-service läuft hier nicht. Senden und Verlauf antworten deshalb
 * mit 502, und solange es die Weiterleitung des Streams noch nicht gibt,
 * antwortet /api/stream mit 404. Wichtig ist nur, dass die Antwort nicht 401
 * oder 403 ist. Was sonst kommt, prüfen die Tests der Weiterleitungen.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PublicApiSecurityTest {

    /** Ein Raum aus Spec 3.5, damit die Anfrage so aussieht wie aus dem Browser. */
    private static final String ROOM_ID = "9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061";

    @Autowired
    private TestRestTemplate restTemplate;

    /** Der Verlauf geht ohne Token durch. */
    @Test
    void historyNeedsNoToken() {
        ResponseEntity<String> response = restTemplate.getForEntity("/api/history?roomId=" + ROOM_ID, String.class);

        int status = response.getStatusCode().value();
        assertThat(status).isNotIn(401, 403);
    }

    /**
     * Senden geht ohne Token durch, und zwar auch ohne CSRF-Token. CSRF ist im
     * Gateway schon ganz ausgeschaltet. Dieser Test merkt, falls jemand es
     * wieder einschaltet: Dann käme hier 403.
     */
    @Test
    void sendingNeedsNoTokenAndNoCsrfToken() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        String body = "{\"roomId\":\"" + ROOM_ID + "\",\"senderId\":\"web-1\",\"senderName\":\"Anna\",\"content\":\"Hallo\"}";
        HttpEntity<String> request = new HttpEntity<>(body, headers);

        ResponseEntity<String> response = restTemplate.postForEntity("/api/messages", request, String.class);

        int status = response.getStatusCode().value();
        assertThat(status).isNotIn(401, 403);
    }

    /** Der Stream geht ohne Token durch. */
    @Test
    void streamNeedsNoToken() {
        ResponseEntity<String> response = restTemplate.getForEntity("/api/stream?roomId=" + ROOM_ID, String.class);

        int status = response.getStatusCode().value();
        assertThat(status).isNotIn(401, 403);
    }

    /**
     * Was nicht ausdrücklich freigegeben ist, verlangt weiterhin ein Token.
     * /api/me liegt auch unter /api, gehört aber nicht zur Chat-Oberfläche.
     */
    @Test
    void otherPathsStillNeedToken() {
        ResponseEntity<String> response = restTemplate.getForEntity("/api/me", String.class);

        int status = response.getStatusCode().value();
        assertThat(status).isEqualTo(401);
    }
}
