package ch.benedict.m321.webgateway.proxy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Eine Attrappe des chat-service für die Tests des Gateways.
 *
 * <p>Sie benutzt den kleinen HTTP-Server aus der Java-Standardbibliothek, so
 * wie die Keycloak-Attrappe in KeycloakProxyControllerTest. Getestet wird
 * nicht der chat-service, sondern ob das Gateway Anfrage und Antwort
 * unverändert durchreicht. Dafür braucht es kein Docker und keine neue
 * Abhängigkeit.
 *
 * <p>Pro Test legt man fest, wie die Attrappe auf welchen Pfad antwortet. Sie
 * merkt sich jede Anfrage, damit der Test prüfen kann, was angekommen ist.
 *
 * <p>Für den Stream kann sie eine Antwort mit text/event-stream offen halten.
 * Der Test entscheidet dann selbst, wann sie welche Zeilen schreibt.
 */
class FakeChatService {

    /** Was die Attrappe auf einen Pfad antworten soll. */
    record CannedResponse(int status, String contentType, String body) {
    }

    /** Was bei der Attrappe angekommen ist. */
    record ReceivedRequest(String method, String path, String query, String contentType,
                           String lastEventId, String body) {
    }

    /** Der Pfad, auf dem die Attrappe einen Stream offen halten kann. */
    private static final String STREAM_PATH = "/stream";

    private final HttpServer server;

    private final Map<String, CannedResponse> responses = new HashMap<>();

    private final List<ReceivedRequest> receivedRequests = new ArrayList<>();

    /** Ob die Attrappe auf /stream einen offenen Stream liefert statt einer festen Antwort. */
    private boolean streamEnabled;

    /** Der offene Stream zum Gateway, oder null, solange keiner offen ist. */
    private HttpExchange openStream;

    /** Startet die Attrappe auf einem freien Port. */
    static FakeChatService start() throws IOException {
        return start(0);
    }

    /**
     * Startet die Attrappe auf einem bestimmten Port.
     *
     * <p>Das braucht der Test «chat-service gestoppt»: Danach startet er die
     * Attrappe auf demselben Port neu, weil das Gateway sich die Adresse beim
     * Start gemerkt hat.
     */
    static FakeChatService start(int port) throws IOException {
        return new FakeChatService(port);
    }

    /** Erzeugt den Server und beginnt, Anfragen anzunehmen. */
    private FakeChatService(int port) throws IOException {
        InetSocketAddress address = new InetSocketAddress("127.0.0.1", port);
        this.server = HttpServer.create(address, 0);
        this.server.createContext("/", this::handle);
        this.server.start();
    }

    /** Die Adresse, unter der das Gateway die Attrappe erreicht. */
    String url() {
        return "http://127.0.0.1:" + port();
    }

    /** Der Port, auf dem die Attrappe horcht. */
    int port() {
        InetSocketAddress address = server.getAddress();
        return address.getPort();
    }

    /** Legt fest, was die Attrappe auf einen Pfad antwortet, zum Beispiel "/messages". */
    synchronized void respondTo(String path, int status, String contentType, String body) {
        CannedResponse response = new CannedResponse(status, contentType, body);
        responses.put(path, response);
    }

    /** Alle Anfragen seit dem letzten reset(), in der Reihenfolge des Eintreffens. */
    synchronized List<ReceivedRequest> receivedRequests() {
        return new ArrayList<>(receivedRequests);
    }

    /** Vergisst alle Antworten und Anfragen, damit jeder Test sauber beginnt. */
    synchronized void reset() {
        responses.clear();
        receivedRequests.clear();
        streamEnabled = false;
        if (openStream != null) {
            openStream.close();
            openStream = null;
        }
    }

    /**
     * Ab jetzt antwortet die Attrappe auf /stream mit 200 und text/event-stream
     * und hält die Verbindung offen, so wie der echte chat-service.
     */
    synchronized void enableStream() {
        streamEnabled = true;
    }

    /**
     * Wartet, bis das Gateway sich mit dem Stream verbunden hat, höchstens
     * maxWaitMillis. Gibt zurück, ob es geklappt hat.
     */
    boolean waitForOpenStream(long maxWaitMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + maxWaitMillis;
        boolean open = hasOpenStream();
        while (!open && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
            open = hasOpenStream();
        }
        return open;
    }

    /**
     * Schreibt ein Ereignis in den offenen Stream, so wie Spring es im
     * chat-service tut: id:, data: und eine Leerzeile. Danach flush(), damit
     * es sofort beim Gateway ist.
     */
    synchronized void sendEvent(String id, String data) throws IOException {
        String event = "id:" + id + "\n" + "data:" + data + "\n\n";
        byte[] bytes = event.getBytes(StandardCharsets.UTF_8);
        OutputStream output = openStream.getResponseBody();
        output.write(bytes);
        output.flush();
    }

    /** Ob gerade ein Stream zum Gateway offen ist. */
    private synchronized boolean hasOpenStream() {
        return openStream != null;
    }

    /**
     * Beendet den Server sofort. Danach lehnt der Port jede Verbindung ab,
     * so wie ein gestoppter chat-service. Ein offener Stream bricht dabei
     * mitten drin ab, ohne sauberes Ende, so wie bei docker compose stop.
     */
    void stop() {
        server.stop(0);
    }

    /**
     * Beantwortet eine Anfrage: merkt sie sich und schickt die festgelegte
     * Antwort. Ist für den Pfad nichts festgelegt, antwortet sie mit 404.
     */
    private void handle(HttpExchange exchange) throws IOException {
        ReceivedRequest received = readRequest(exchange);
        String path = received.path();
        CannedResponse response = rememberAndFindResponse(received, path);

        if (shouldOpenStream(path)) {
            openStream(exchange);
            return;
        }

        if (response.contentType() != null) {
            exchange.getResponseHeaders().set("Content-Type", response.contentType());
        }
        byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(response.status(), body.length);
        OutputStream output = exchange.getResponseBody();
        output.write(body);
        exchange.close();
    }

    /** Liest Methode, Pfad, Query, Content-Type und Körper einer Anfrage. */
    private ReceivedRequest readRequest(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getQuery();
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        String lastEventId = exchange.getRequestHeaders().getFirst("Last-Event-ID");
        byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
        String body = new String(bodyBytes, StandardCharsets.UTF_8);
        return new ReceivedRequest(method, path, query, contentType, lastEventId, body);
    }

    /** Ob diese Anfrage einen offenen Stream bekommen soll. */
    private synchronized boolean shouldOpenStream(String path) {
        return streamEnabled && STREAM_PATH.equals(path);
    }

    /**
     * Schickt die Kopfzeilen eines Streams und hält die Verbindung offen.
     * Länge 0 heisst bei diesem Server: Der Körper kommt in Stücken, und
     * sein Ende ist offen.
     */
    private void openStream(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        synchronized (this) {
            openStream = exchange;
        }
    }

    /**
     * Merkt sich die Anfrage und sucht die passende Antwort. Beides in einer
     * synchronisierten Methode, weil der Server in einem eigenen Thread läuft.
     */
    private synchronized CannedResponse rememberAndFindResponse(ReceivedRequest received, String path) {
        receivedRequests.add(received);
        CannedResponse response = responses.get(path);
        if (response == null) {
            response = new CannedResponse(404, "text/plain", "nicht festgelegt");
        }
        return response;
    }
}
