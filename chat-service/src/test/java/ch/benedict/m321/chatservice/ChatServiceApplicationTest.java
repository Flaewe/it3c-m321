package ch.benedict.m321.chatservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Prüft, dass der Spring-Kontext überhaupt hochfährt.
 *
 * Ein RabbitMQ wird dafür nicht gebraucht. Der Listener-Container des
 * Zustellwegs versucht zwar schon beim Start, sich zu verbinden. Findet er
 * keinen Broker, meldet er "Broker not available" und versucht es im
 * Hintergrund alle paar Sekunden wieder. Der Start wartet nicht darauf.
 * Genau so soll es auch im Betrieb sein: Ist RabbitMQ kurz weg, startet
 * der Dienst trotzdem und verbindet sich, sobald der Broker da ist.
 *
 * Eine Datenbank wird ebenfalls nicht gebraucht. Spring baut zwar beim
 * Start den Verbindungs-Pool für /history, verbindet sich aber noch nicht:
 * initialization-fail-timeout: -1 in application.yml sagt dem Pool, dass er
 * ohne Datenbank starten darf, und sql.init.mode: never verhindert, dass
 * Spring beim Start ein SQL-Skript ausführen will. Die erste Verbindung
 * entsteht erst beim ersten Aufruf von /history (Spec 3.4).
 */
@SpringBootTest
class ChatServiceApplicationTest {

    /** Fährt der Kontext ohne Broker hoch? Mehr prüft dieser Test bewusst nicht. */
    @Test
    void contextLoads() {
        // Kein Assert nötig. Fährt der Kontext nicht hoch, wirft Spring
        // eine Exception und der Test wird rot.
    }
}
