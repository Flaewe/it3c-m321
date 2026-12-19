package ch.benedict.m321.webgateway.proxy;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Ein kleiner SSE-Client für die Tests, so wie ihn auch ein Browser hätte.
 *
 * <p>Eine eigene Kopie der Klasse aus dem chat-service. Es gibt bewusst kein
 * gemeinsames Modul zwischen den Diensten (PLANUNG.md, Abschnitt 5).
 *
 * <p>Er verbindet sich, liest in einem eigenen Thread Zeile für Zeile mit und
 * sammelt die Werte der id:- und data:-Zeilen. Gegenüber dem Vorbild merkt er
 * sich zusätzlich den Status, alle Zeilen und ob der Stream sauber zu Ende
 * ging. Das braucht der Test des Gateways für 502 und für den Abbruch.
 */
class SseTestClient implements AutoCloseable {

    /** Ein eigener HttpClient pro Verbindung, damit close() wirklich trennt. */
    private final HttpClient httpClient;

    private final Thread readerThread;

    private final List<String> ids = new ArrayList<>();

    private final List<String> data = new ArrayList<>();

    private final List<String> lines = new ArrayList<>();

    private int statusCode;

    private String contentType;

    private InputStream body;

    private boolean closed;

    private boolean endedNormally;

    /**
     * Öffnet die Verbindung und beginnt mitzulesen.
     *
     * <p>lastEventId darf null sein. Dann geht keine Kopfzeile Last-Event-ID
     * mit, wie bei einem Client, der sich zum ersten Mal verbindet.
     */
    SseTestClient(String url, String lastEventId) {
        // HTTP/1.1 ausdrücklich: Sonst versucht der Client zuerst HTTP/2.
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .build();

        URI uri = URI.create(url);
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(uri)
                .header("Accept", "text/event-stream");
        if (lastEventId != null) {
            requestBuilder.header("Last-Event-ID", lastEventId);
        }
        HttpRequest request = requestBuilder.build();

        this.readerThread = new Thread(() -> readStream(request), "sse-test-client");
        this.readerThread.setDaemon(true);
        this.readerThread.start();
    }

    /** Die Werte aller id:-Zeilen bisher, in der Reihenfolge des Eintreffens. */
    synchronized List<String> ids() {
        return new ArrayList<>(ids);
    }

    /** Die Werte aller data:-Zeilen bisher, in der Reihenfolge des Eintreffens. */
    synchronized List<String> data() {
        return new ArrayList<>(data);
    }

    /** Alle Zeilen des Körpers bisher, auch die, die weder id: noch data: sind. */
    synchronized List<String> lines() {
        return new ArrayList<>(lines);
    }

    /** Der Status der Antwort, oder 0, solange noch keine Antwort da ist. */
    synchronized int statusCode() {
        return statusCode;
    }

    /** Der Content-Type der Antwort, oder null, solange noch keine Antwort da ist. */
    synchronized String contentType() {
        return contentType;
    }

    /**
     * Ob der Server den Körper sauber beendet hat. Bricht die Verbindung mitten
     * drin ab, bleibt das false.
     */
    synchronized boolean endedNormally() {
        return endedNormally;
    }

    /**
     * Wartet, bis die Antwort mit ihren Kopfzeilen da ist, höchstens
     * maxWaitMillis. Ob es gereicht hat, prüft der Test selbst mit statusCode().
     */
    void waitForResponse(long maxWaitMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + maxWaitMillis;
        int current = statusCode();
        while (current == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
            current = statusCode();
        }
    }

    /**
     * Wartet, bis mindestens so viele Ereignisse da sind, höchstens
     * maxWaitMillis. Ob es gereicht hat, prüft der Test selbst mit ids().
     */
    void waitForEvents(int expectedCount, long maxWaitMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + maxWaitMillis;
        List<String> current = ids();
        while (current.size() < expectedCount && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
            current = ids();
        }
    }

    /**
     * Wartet, bis der Lese-Thread fertig ist, also der Server die Verbindung
     * beendet hat, höchstens maxWaitMillis.
     */
    void waitForEnd(long maxWaitMillis) throws InterruptedException {
        readerThread.join(maxWaitMillis);
    }

    /**
     * Trennt die Verbindung wirklich: Der InputStream wird geschlossen und
     * der HttpClient sofort beendet. Für den Server sieht das aus wie ein
     * Browser-Tab, der geschlossen wird.
     */
    @Override
    public void close() throws IOException {
        InputStream bodyToClose;
        synchronized (this) {
            closed = true;
            bodyToClose = body;
        }
        if (bodyToClose != null) {
            bodyToClose.close();
        }
        httpClient.shutdownNow();
    }

    /**
     * Läuft im eigenen Thread: Verbindung aufbauen, dann Zeile für Zeile
     * lesen, bis der Server oder close() die Verbindung beendet.
     */
    private void readStream(HttpRequest request) {
        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            InputStream responseBody = response.body();
            rememberResponse(response, responseBody);

            InputStreamReader streamReader = new InputStreamReader(responseBody, StandardCharsets.UTF_8);
            BufferedReader reader = new BufferedReader(streamReader);
            String line = reader.readLine();
            while (line != null) {
                handleLine(line);
                line = reader.readLine();
            }
            synchronized (this) {
                endedNormally = true;
            }
        } catch (IOException exception) {
            // Die Verbindung ist zu, durch close() oder durch einen Abbruch.
            // Für den Test ist das kein Fehler: Er prüft, was angekommen ist.
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Merkt sich Status, Content-Type und Body. Wurde close() schon aufgerufen,
     * bevor die Antwort da war, schliessen wir den Body gleich selbst.
     */
    private void rememberResponse(HttpResponse<InputStream> response, InputStream responseBody) throws IOException {
        String headerValue = response.headers().firstValue("Content-Type").orElse(null);
        int status = response.statusCode();
        boolean alreadyClosed;
        synchronized (this) {
            statusCode = status;
            contentType = headerValue;
            body = responseBody;
            alreadyClosed = closed;
        }
        if (alreadyClosed) {
            responseBody.close();
        }
    }

    /**
     * Wertet eine Zeile aus. Nach "id:" und "data:" darf ein Leerzeichen
     * stehen oder nicht, beides ist gültiges SSE. Spring schreibt es ohne
     * Leerzeichen.
     */
    private synchronized void handleLine(String line) {
        lines.add(line);
        if (line.startsWith("id:")) {
            String value = valueAfterColon(line, "id:");
            ids.add(value);
        } else if (line.startsWith("data:")) {
            String value = valueAfterColon(line, "data:");
            data.add(value);
        }
    }

    /** Der Text nach dem Feldnamen, ohne ein einzelnes führendes Leerzeichen. */
    private String valueAfterColon(String line, String field) {
        String value = line.substring(field.length());
        if (value.startsWith(" ")) {
            value = value.substring(1);
        }
        return value;
    }
}
