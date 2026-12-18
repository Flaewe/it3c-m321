package ch.benedict.m321.chatservice.history;

import ch.benedict.m321.chatservice.dto.ChatMessage;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Der Verlauf nach aussen: GET /history?roomId=...&limit=50 (Spec 3.4).
 *
 * <p>Die Seite holt hier nach jedem Verbindungsaufbau die letzten
 * Nachrichten eines Raums. Der Stream liefert nur, was ab jetzt kommt. Was
 * vorher war, steht nur in der Datenbank.
 */
@RestController
@Slf4j
@RequiredArgsConstructor
public class HistoryController {

    private final MessageHistoryRepository messageHistoryRepository;

    /**
     * Liefert die neuesten {@code limit} Nachrichten eines Raums, die älteste oben.
     *
     * <p>roomId ist bewusst eine UUID und kein String. Ist sie keine gültige
     * UUID, antwortet Spring selbst mit 400, gleich wie beim Stream. Dafür
     * braucht es hier keinen eigenen Code.
     */
    @GetMapping("/history")
    public List<ChatMessage> history(@RequestParam UUID roomId,
                                     @RequestParam(defaultValue = "50") int limit) {
        return messageHistoryRepository.findLatest(roomId, limit);
    }

    /**
     * Antwortet mit 503, wenn die Datenbank nicht erreichbar ist.
     *
     * <p>Ohne diese Methode käme ein 500, und die Seite könnte eine fehlende
     * Datenbank nicht von einem echten Fehler unterscheiden. 503 sagt: Es
     * lohnt sich, es später wieder zu versuchen. Der Live-Weg läuft
     * unterdessen weiter, weil er die Datenbank nicht braucht (Spec 3.4).
     *
     * <p>Die Methode steht in diesem Controller und nicht in einem
     * globalen Handler, weil nur /history die Datenbank benutzt.
     */
    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<String> handleDatabaseNotAvailable(DataAccessException exception) {
        log.warn("Database not reachable, history not available: {}", exception.getMessage());

        String body = "Verlauf nicht verfügbar.";
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .contentType(MediaType.TEXT_PLAIN)
                .body(body);
    }
}
