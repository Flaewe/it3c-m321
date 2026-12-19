# Spezifikation — Chat-Oberfläche (web-ui)

**Datei:** `docs/spec-chat-oberflaeche.md`
**Modul:** M321 · **Klasse:** IT3c · **Bewertung:** 3
**Autor:** Flavio Campigotto · **Stand:** 18.12.2026

Die web-ui ist die Seite, die der Benutzer im Browser sieht. Dort gibt er seinen Namen ein, wählt einen Raum aus, liest den Verlauf, sendet Nachrichten und sieht, wie neue Nachrichten live eintreffen.

Diese Spezifikation ist so geschrieben, dass jemand anderes die Seite daraus bauen kann, ohne nachfragen zu müssen. Wenn es bei einer Entscheidung mehrere Wege gab, steht der verworfene Weg ebenfalls dabei.

---

## 1. Zweck und Abgrenzung

### 1.1 Was die Seite tut

Die Seite ist der einzige Teil des Systems, den ein Mensch direkt benutzt. Sie fragt nach dem Namen, zeigt den Chatverlauf an, nimmt den Text des Benutzers entgegen und sendet ihn ab. Zudem öffnet sie den SSE-Stream für den gewählten Raum. Da sich Verlauf und Stream überlappen können, entstehen manchmal Doppelte. Diese werden von der Seite entfernt.

Die Seite spricht nur mit dem Gateway unter `localhost:8080`. Den chat-service, den batch-writer und die Datenbank kennt sie nicht.

### 1.2 Was die Seite bewusst nicht tut

| Nicht enthalten | Warum |
|---|---|
| Räume anlegen oder löschen | Die Liste ist fest und besteht aus zwei Räumen mit festen UUIDs. Das gehört in eine spätere Ausbaustufe. |
| Benutzer an- oder abmelden | Keycloak und das Gateway sind zwar schon da. Jedoch gibt es in dieser Ausbaustufe keine Anmeldung. Der Name wird auf dem Startbildschirm eingegeben, die `senderId` erzeugt die Seite selbst (5.2). Dafür muss das Gateway die drei `/api/…`-Pfade ohne Token zulassen (3.7). |
| Nachrichten löschen oder bearbeiten | Ist nicht Teil der Aufgabe. |
| Benachrichtigungen, Lesebestätigungen, Emojis | Keine Extras, siehe Abschnitt 7. |
| CORS-Header setzen oder prüfen | Alles kommt aus derselben Origin, siehe 3.1. |
| Speichern im Browser | Nichts wird in localStorage, sessionStorage, IndexedDB oder Cookies gespeichert. Sonst gäbe es ein zweites Modell neben dem Verlauf und dem Stream. Name und `senderId` liegen nur im Arbeitsspeicher der Seite (React-State). Nach einem Neuladen gibt man den Namen deshalb neu ein. |

### 1.3 Einordnung im Gesamtsystem

```text
Browser
  │
  │  nur localhost:8080
  ▼
web-gateway  ──statisch──▶  index.html + JS + CSS
  │
  ├─ POST /api/messages  ──▶  chat-service:8080/messages
  ├─ GET  /api/stream     ──▶  chat-service:8080/stream?roomId=…
  └─ GET  /api/history    ──▶  chat-service:8080/history?roomId=…
```

Der Browser weiss nicht, dass es einen chat-service gibt. Er sieht nur `localhost:8080`. Dahinter stecken die Seite, der Senden-Endpunkt, der Stream und der Verlauf. Nur das Gateway veröffentlicht einen Port nach aussen (5.1).

---

## 2. Technologie

**React:** Vite und Vitest liefern die Build- und Testumgebung. Zudem stellt React fremden Text von selbst als Text dar. Aufgrund dessen muss man nie `dangerouslySetInnerHTML` schreiben.

**Das Gateway liefert die Seite aus:** So haben Seite, Senden, Stream und Verlauf dieselbe Origin. Das heisst, Protokoll, Host und Port sind bei allen vier gleich. Deshalb prüft der Browser keinen CORS-Header.

**Die Seite wird im Dockerfile gebaut:** Das Blatt verlangt: «Wer ein Build-Werkzeug braucht, baut im Dockerfile». Deshalb baut das Dockerfile des Gateways zuerst die web-ui mit Node und kopiert das Ergebnis danach zu den statischen Dateien des Gateways. Auf dem Rechner braucht man dafür also kein Node (3.7).

**EventSource:** Wenn eine offene Verbindung abbricht, verbindet sich der Browser damit von selbst neu. Dabei schickt er die letzte empfangene `id:` als Kopfzeile `Last-Event-ID` mit. Jedoch gibt EventSource für immer auf, wenn der Server bei einem Versuch mit einem Fehler-Status antwortet. Diesen Fall muss die Seite selbst abfangen (5.6).

---

## 3. Vertrag

### 3.1 Pfade am Gateway

Alle Aufrufe laufen gegen dieselbe Origin `http://localhost:8080`. Keiner davon braucht ein Token (3.7).

| Pfad | Methode | Was es tut |
|---|---|---|
| `/` | GET | Liefert `index.html` und die gebundenen JS- und CSS-Dateien der web-ui |
| `/api/messages` | POST | Leitet an `chat-service:8080/messages` weiter |
| `/api/stream?roomId=…` | GET | Leitet an `chat-service:8080/stream?roomId=…` weiter, ungepuffert und mit `Last-Event-ID` (3.3) |
| `/api/history?roomId=…&limit=50` | GET | Leitet an `chat-service:8080/history?roomId=…&limit=50` weiter |

Antworten des chat-service (zum Beispiel 202, 400 oder 503) reicht das Gateway unverändert weiter. Ist der chat-service nicht erreichbar, antwortet das Gateway selbst mit **502** (3.7).

**Warum ohne CORS:** Der Browser prüft CORS nur, wenn eine Seite von Origin A Daten von Origin B holt. Hier kommen die Seite und alle Aufrufe jedoch von derselben Origin, nämlich `http://localhost:8080`. Für den Browser ist das «same origin». Aufgrund dessen gibt es keinen Grund, einen `Access-Control-Allow-Origin`-Header zu setzen oder zu erwarten.

### 3.2 Senden

```http
POST http://localhost:8080/api/messages
Content-Type: application/json

{
  "roomId": "9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061",
  "senderId": "web-7c1e4b2a-5d3f-4e8a-9b6c-2f1d0e9a8b7c",
  "senderName": "Anna",
  "content": "Hallo Welt"
}
```

`senderId` und `senderName` kommen aus dem Arbeitsspeicher der Seite (5.2).

**Antwort bei Erfolg:**

```http
HTTP/1.1 202
Content-Type: application/json

{
  "id": "0b3c2f5a-1111-4a2b-8c3d-4e5f60718293",
  "sentAt": "2026-12-18T09:15:30.123456Z"
}
```

**Antwort bei leerem oder fehlendem `content`:**

```http
HTTP/1.1 400
Content-Type: application/json

{ "timestamp": "…", "status": 400, "error": "Bad Request", "path": "/messages" }
```

Das ist die Standard-Fehlerantwort von Spring. Die Seite liest diesen Körper nicht aus, sondern zeigt einen eigenen Text (5.8). Aufgrund dessen ist am chat-service keine Änderung nötig.

**Antwort, wenn der Broker nicht erreichbar ist:**

```http
HTTP/1.1 503
Content-Type: text/plain

Nachricht nicht gesendet: der Broker ist nicht erreichbar.
```

**Antwort, wenn der chat-service nicht erreichbar ist** (vom Gateway selbst, 3.7):

```http
HTTP/1.1 502
Content-Type: text/plain

Chat-Dienst nicht erreichbar.
```

Bei jedem Fehler zeigt die Seite einen eigenen Text je Status an und lässt den Text im Eingabefeld stehen (5.8, S7).

### 3.3 Stream

```http
GET http://localhost:8080/api/stream?roomId=9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061
```

Der Browser öffnet die Verbindung mit EventSource. Wenn er nach einem Abbruch neu verbindet, setzt er die Kopfzeile `Last-Event-ID` von selbst (Spec Live-Zustellung 1.2).

**Antwort:**

```http
Content-Type: text/event-stream
Cache-Control: no-cache

id:0b3c2f5a-1111-4a2b-8c3d-4e5f60718293
data:{"id":"0b3c2f5a-1111-4a2b-8c3d-4e5f60718293","roomId":"9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061","senderId":"web-7c1e4b2a-5d3f-4e8a-9b6c-2f1d0e9a8b7c","senderName":"Anna","content":"Hallo Welt","sentAt":"2026-12-18T09:15:30.123456Z"}
```

Das Format ist genau gleich wie das, was der chat-service sendet (Spec Live-Zustellung 1.2). Spring schreibt `id:` und `data:` ohne Leerzeichen nach dem Doppelpunkt, wie in Bewertung 2. Das Gateway verändert am Rumpf nichts.

**`Last-Event-ID` weiterreichen:** Schickt der Browser die Kopfzeile `Last-Event-ID` mit, gibt das Gateway sie unverändert an den chat-service weiter. Sonst funktioniert das Nachholen aus Bewertung 2 (Spec Live-Zustellung 3.6) hinter dem Gateway nicht mehr. Das Set und das Neuladen des Verlaufs würden den Fehler zwar verdecken. Jedoch würde der chat-service nie erfahren, ab welcher Stelle er nachliefern soll.

**Wie das Gateway den Stream weiterreicht:** Für den Stream verwendet das Gateway RestClient mit `exchange(…)`, nicht mit `retrieve().body(…)`.

- `retrieve().body(…)`, wie heute im `KeycloakProxyController`, liest zuerst die ganze Antwort, bevor es sie zurückgibt. Ein SSE-Stream endet jedoch nie, also würde es für immer warten.
- Mit `exchange(…)` bekommt man den Datenstrom der Antwort (`InputStream`) und kann ihn Stück für Stück weiterreichen.

Innerhalb von `exchange(…)` macht das Gateway Folgendes:

1. Antwortet der chat-service nicht mit 200, gibt das Gateway diesen Status und den Körper unverändert weiter, zum Beispiel 400 bei einer ungültigen `roomId`.
2. Sonst setzt es `Content-Type: text/event-stream` und `Cache-Control: no-cache` und schickt Status und Kopfzeilen mit `flushBuffer()` sofort an den Browser, noch bevor die erste Zeile vom chat-service kommt. Ohne das kämen sie erst mit dem ersten Ereignis an. In einem Raum, in dem gerade niemand schreibt, würde EventSource dann nie `onopen` auslösen, und die Seite würde den Verlauf nicht laden (5.3).
3. Danach liest es den Datenstrom Zeile für Zeile, schreibt jede Zeile in die Antwort an den Browser und ruft danach `flush()` auf.

Das Schreiben muss innerhalb von `exchange(…)` passieren. Dies liegt daran, dass RestClient die Verbindung zum chat-service schliesst, sobald `exchange(…)` zurückkehrt.

**Kein Puffer, keine Kompression, kein Zeitlimit:** Das Gateway puffert den Stream nicht und setzt keine Kompression auf `text/event-stream`. Zudem gibt es kein Zeitlimit, nach dem eine inaktive Verbindung geschlossen wird. Das gilt an zwei Stellen:

- **RestClient:** Für den Stream wird kein Read-Timeout gesetzt.
- **Spring MVC im Gateway selbst:** Das Zeitlimit von etwa 30 Sekunden aus Bewertung 2 gilt hier nicht, deshalb braucht es keine Einstellung. Dies liegt daran, dass `spring.mvc.async.request-timeout` nur für asynchrone Requests gilt, zum Beispiel für den `SseEmitter` im chat-service. Der Stream-Endpunkt im Gateway schreibt jedoch selbst und läuft synchron im Thread der Anfrage. Gemessen mit Gegenprobe 3 in Schritt 5 des Plans: Mit `request-timeout: 5000` blieb der 35-Sekunden-Test grün. Der Preis dafür: Jeder offene Stream belegt einen Thread von Tomcat. Für zwei Räume und wenige Fenster ist das kein Problem.

**Fehler beim Verbindungsaufbau:** Erreicht das Gateway den chat-service nicht, wirft `exchange(…)` eine `ResourceAccessException`, bevor etwas an den Browser geschrieben wurde. Das Gateway antwortet dann mit 502 und `text/plain`, nicht mit `text/event-stream` (3.7). Was die Seite dann macht, steht in 5.6.

**Der chat-service schickt beim Verbindungsaufbau eine Kommentarzeile:** Das `flushBuffer()` im Gateway hilft nur, wenn `exchange(…)` überhaupt zurückkehrt. Dafür muss der chat-service seinen Status und seine Kopfzeilen schicken. Spring schickt sie bei einem `SseEmitter` jedoch erst mit dem ersten Byte. In einem stillen Raum käme vom chat-service also gar nichts, das Gateway würde in `exchange(…)` warten, und der Browser bekäme nie `onopen`. Deshalb schickt der `StreamController` beim Verbindungsaufbau sofort die Zeile `:connected`. Eine Zeile, die mit `:` beginnt, ist in SSE ein Kommentar. EventSource ignoriert sie, aber Status und Kopfzeilen gehen dadurch sofort hinaus, beim chat-service und danach beim Gateway. Die Zählungen aus Bewertung 2 (`grep -c '^id:'`) und das Nachholen mit `Last-Event-ID` sind davon nicht betroffen, weil die Zeile weder `id:` noch `data:` enthält.

**Abbruch, während der Stream offen ist:** Wird der chat-service gestoppt, während ein Stream läuft (S5), bricht das Lesen innerhalb von `exchange(…)` ab. Das Gateway beendet die Antwort an den Browser dann normal. Es schreibt keinen 502, weil die Antwort schon läuft und Status und Kopfzeilen längst verschickt sind. Mit dem normalen Ende verbindet sich EventSource von selbst neu (5.6, Fall 1). Dasselbe gilt, wenn der Browser trennt: Das Gateway hört auf zu lesen und schliesst die Verbindung zum chat-service.

### 3.4 Verlauf (neu)

```http
GET http://localhost:8080/api/history?roomId=9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061&limit=50
```

**Antwort:**

```http
HTTP/1.1 200
Content-Type: application/json

[
  {
    "id": "0b3c2f5a-1111-4a2b-8c3d-4e5f60718293",
    "roomId": "9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061",
    "senderId": "web-7c1e4b2a-5d3f-4e8a-9b6c-2f1d0e9a8b7c",
    "senderName": "Anna",
    "content": "Hallo Welt",
    "sentAt": "2026-12-18T09:15:30.123456Z"
  }
]
```

| Eigenschaft | Wert |
|---|---|
| Reihenfolge | Älteste oben, also `sent_at ASC` (S2) |
| Anzahl | Höchstens `limit` (Vorgabe 50), und zwar die **neuesten** `limit` des Raums |
| Leerer Raum | `200` mit `[]` |
| Unbekannte `roomId` | `200` mit `[]` |
| `roomId` ist keine gültige UUID | `400`, gleich wie beim Stream |
| Datenbank nicht erreichbar | `503` mit `text/plain` «Verlauf nicht verfügbar.» |

**Die neuesten 50, aber älteste oben:** Der chat-service holt zuerst die neuesten Nachrichten mit `ORDER BY sent_at DESC LIMIT ?`. Danach dreht er die Liste um, bevor er sie zurückgibt. So steht in der Antwort die älteste der 50 oben. Würde er direkt `ORDER BY sent_at ASC LIMIT ?` abfragen, käme er jedoch an die ältesten 50 des Raums, und neue Nachrichten würden im Verlauf fehlen.

**Warum eine Änderung am Backend:** Bisher hat der chat-service keine Datenbankverbindung. Er schreibt selbst nichts und liest auch nichts. Die Tabelle `message` wurde vom batch-writer angelegt (Spec batch-writer 4.1). Damit der chat-service sie lesen kann, bekommt er eine neue Abhängigkeit auf PostgreSQL und JdbcTemplate sowie einen Endpunkt `GET /history`. Der batch-writer bleibt der einzige, der schreibt, und der chat-service ist der einzige, der liest. So bleibt die Trennung erhalten, die `PLANUNG.md` vorgibt.

**Der chat-service startet auch ohne Datenbank:** Der Live-Weg (Senden und Stream) darf nicht von der Datenbank abhängen. Sonst wäre S5 aus Bewertung 2 kaputt, also die Live-Zustellung ohne Datenbank. Deshalb gilt:

- Der chat-service startet und stellt live zu, auch wenn PostgreSQL beim Start fehlt.
- Damit das sicher so ist, wird `spring.datasource.hikari.initialization-fail-timeout=-1` und `spring.sql.init.mode=never` gesetzt. Zudem bekommt der chat-service kein JPA und kein Flyway, weil beide beim Start eine Verbindung brauchen.
- Zudem wird `spring.datasource.hikari.connection-timeout=2000` gesetzt. Ohne diese Einstellung würde `/history` bei fehlender Datenbank 30 Sekunden warten, bevor der 503 kommt, und so lange würde die Seite auf den Verlauf warten.
- `GET /history` fängt Datenbankfehler (`DataAccessException`) ab und antwortet dann mit `503` und «Verlauf nicht verfügbar.».

### 3.5 Die zwei festen Räume

| Name | UUID |
|---|---|
| Allgemein | `9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061` |
| Entwicklung | `9a8b7c6d-2222-4e3f-9a0b-00000000000b` |

Die Liste steht im Frontend-Code als Konstante. Es gibt kein `POST /rooms` und kein `DELETE /rooms`.

### 3.6 Was nicht versprochen wird

- **Keine Benachrichtigungen** nach einem Tab-Wechsel oder im Hintergrund.
- **Keine vollständige Offline-Zustellung.** Nach einer Unterbrechung lädt die Seite den Verlauf neu (5.6). Was in der Lücke lag, kommt dadurch zurück, jedoch nur, wenn der batch-writer es schon in die Datenbank geschrieben hat und es zu den neuesten 50 des Raums gehört.
- **Kein Scrollen in den Verlauf.** Es gibt nur die neuesten 50 Nachrichten. Ein «weitere laden»-Knopf wäre zwar kein Extra, ist aber auch nicht gefordert.
- **Kein erneuter Versuch, solange der Stream offen ist.** Die Seite lädt den Verlauf nur bei `onopen` (5.3, 5.6). Ist PostgreSQL beim Betreten des Raums noch nicht bereit, zum Beispiel direkt nach `docker compose up`, weil der chat-service bewusst kein `depends_on: postgres` hat (3.4), erscheint «Verlauf zurzeit nicht verfügbar.». Kommt die Datenbank kurz darauf, bleibt der Hinweis stehen, bis es ein neues `onopen` gibt: beim nächsten Betreten des Raums, nach einem Neuladen oder nach einer Neuverbindung des Streams. Live-Nachrichten kommen in der ganzen Zeit trotzdem an. Das ist bewusst so: Der Fall ist selten, weil PostgreSQL meist vor dem chat-service bereit ist, und ein zusätzlicher Timer im Hook wäre ein Extra, das niemand prüft (Abschnitt 7).

### 3.7 Nötige Änderungen am Backend

Die Seite funktioniert nur, wenn das Backend an mehreren Stellen angepasst wird. Jede Änderung ist hier begründet.

| Wo | Änderung | Begründung |
|---|---|---|
| web-gateway, `SecurityConfig.java` | Die drei `/api/…`-Pfade und `/error` ohne Token zulassen | Heute steht in Zeile 42 `anyRequest().authenticated()`. Ohne Login würde deshalb jeder Aufruf mit 401 abgelehnt. In dieser Ausbaustufe gibt es jedoch keine Anmeldung (1.2). Warum auch `/error` dazugehört, steht unten. |
| web-gateway, `ChatProxyController` (neu) | Senden, Verlauf und Stream weiterleiten. Ist der chat-service nicht erreichbar, mit `502` und `text/plain` antworten | Der Browser erreicht das Gateway weiterhin, nur das Gateway bekommt keine Verbindung zum chat-service. Ohne eigene Antwort käme ein 500 mit Spring-Fehlerseite, und die Seite könnte diesen Fall nicht von anderen Fehlern unterscheiden (S7). |
| web-gateway, Stream-Weiterleitung | RestClient mit `exchange(…)`, Kopfzeilen sofort mit `flushBuffer()`, danach Zeile für Zeile mit `flush()`, `Last-Event-ID` weiterreichen, kein Read-Timeout | Siehe 3.3. Ohne `exchange(…)` würde der Stream nie beim Browser ankommen. Ohne `flushBuffer()` gäbe es in einem stillen Raum kein `onopen`. Ohne `Last-Event-ID` wäre das Nachholen aus Bewertung 2 hinter dem Gateway tot. Mit einem Read-Timeout würde der Stream in einem stillen Raum abbrechen. Eine Einstellung für das Zeitlimit von Spring MVC braucht es nicht, weil der Endpunkt synchron läuft. |
| web-gateway, `Dockerfile` | Keine Änderung nötig, nur prüfen | Das Dockerfile hat schon eine Stufe `ui` mit `node:22-alpine`, die die web-ui baut und nach `static/` kopiert. Das erfüllt das Blatt: «Wer ein Build-Werkzeug braucht, baut im Dockerfile». Spring Boot liefert alles unter `static/` von selbst aus. |
| `docker-compose.yml` | Der chat-service bekommt `POSTGRES_HOST`, `POSTGRES_DB`, `POSTGRES_USER` und `POSTGRES_PASSWORD`, aber bewusst **kein** `depends_on: postgres` | Der chat-service braucht die Verbindungsdaten für `/history`. Er liest sie mit denselben Variablen wie der batch-writer (Spec batch-writer 5.1). Ein `depends_on: postgres` würde jedoch «startet auch ohne Datenbank» (3.4) widersprechen. |
| chat-service | Neuer Endpunkt `GET /history`, Start auch ohne Datenbank | Siehe 3.4. |
| chat-service, `StreamController` | Beim Verbindungsaufbau sofort die Kommentarzeile `:connected` schicken | Spring schickt Status und Kopfzeilen eines `SseEmitter` erst mit dem ersten Byte. Ohne die Zeile gäbe es in einem stillen Raum kein `onopen`, und die Seite würde den Verlauf nicht laden. Siehe 3.3. |

**Schon vorhanden und unverändert:** Die statischen Pfade sind in `SecurityConfig.java` Zeile 41 schon freigegeben, und CSRF ist in Zeile 56 schon ganz ausgeschaltet (`csrf.disable()`). Der Build-Kontext des Gateways ist schon das Wurzelverzeichnis, und die `.dockerignore` schliesst `**/node_modules/` und `web-ui/dist/` schon aus.

**Gateway ohne Token, neue Regel:**

```java
.requestMatchers("/api/messages", "/api/stream", "/api/history", "/error").permitAll()
```

Sie steht vor `anyRequest().authenticated()`. Diese Regel bleibt für alles andere bestehen. So kann Keycloak in einer späteren Ausbaustufe wieder für die `/api/…`-Pfade verwendet werden.

**Warum auch `/error`:** Antwortet das Gateway selbst mit einem Fehler, zum Beispiel 400 bei `roomId=abc`, leitet Spring intern auf `/error` weiter. Fällt `/error` unter `anyRequest().authenticated()`, bekommt der Browser 401 statt 400. Ein Test dafür braucht einen echten Port (`RANDOM_PORT`), weil MockMvc diese interne Weiterleitung nicht macht.

**`docker-compose.yml`, neue Teile:**

```yaml
chat-service:
  environment:
    POSTGRES_HOST: postgres
    POSTGRES_DB: ${POSTGRES_DB}
    POSTGRES_USER: ${POSTGRES_USER}
    POSTGRES_PASSWORD: ${POSTGRES_PASSWORD}
  # bewusst kein depends_on: postgres, siehe 3.4
```

Docker Compose liest die `.env` im Wurzelverzeichnis von selbst und setzt die Werte für `${…}` ein.

**502 im Gateway:** RestClient wirft eine `ResourceAccessException`, wenn er den chat-service nicht erreicht (Verbindung abgelehnt oder Name nicht auflösbar). Ein `@ExceptionHandler` fängt sie ab und antwortet mit `502` und «Chat-Dienst nicht erreichbar.». Das gilt für alle drei `/api/…`-Pfade, auch für den Stream. Der Handler steht im `ChatProxyController` und nicht in einem globalen `@RestControllerAdvice`. Dies liegt daran, dass ein globaler Handler auch eine `ResourceAccessException` aus dem `KeycloakProxyController` fangen würde. Bei einem Keycloak-Fehler stünde dann «Chat-Dienst nicht erreichbar.».

---

## 4. Bildschirme

### 4.1 Start: Name und Raumauswahl

```text
┌──────────────────────────────────────────────┐
│  Chat                                        │
│                                              │
│  Dein Name                                   │
│  ┌────────────────────────────────────────┐  │
│  │  Anna                                  │  │  ← S2: zuerst Namen eingeben
│  └────────────────────────────────────────┘  │
│                                              │
│  Raum wählen                                 │
│  ┌────────────────────────────────────────┐  │
│  │  Allgemein                             │  │  ← gesperrt, solange der Name leer ist
│  └────────────────────────────────────────┘  │
│  ┌────────────────────────────────────────┐  │
│  │  Entwicklung                           │  │
│  └────────────────────────────────────────┘  │
│                                              │
└──────────────────────────────────────────────┘
```

Der Benutzer gibt zuerst seinen Namen ein und klickt danach auf einen Raum. Solange `name.trim() === ""` ist, sind beide Raum-Knöpfe `disabled`. Kommt der Benutzer aus einem Raum zurück, steht sein Name schon im Feld.

### 4.2 Chat

```text
┌──────────────────────────────────────────────┐
│  ◄ Räume     Allgemein               Anna    │  ← zurück zur Raumauswahl (S4)
│                                 ● verbunden  │  ← Verbindungsanzeige (S5)
├──────────────────────────────────────────────┤
│                                              │
│  Anna · 10:15                                │  ← fremd: links, grau
│  Hallo Welt                                  │
│                                              │
│                                  Du · 10:16  │  ← eigen: rechts, hellblau
│                                Hallo zurück  │
│                                              │
│  Anna · 10:17                                │  ← fremd, als TEXT, kein HTML (S6)
│  <img src=x onerror=alert(1)>                │
│                                              │
│                                  Du · 10:18  │  ← bricht um (S6)
│                  aaaaaaaaaaaaaaaaaaaaaaaaaa  │
│                  aaaaaaaaaaaaaaaaaaaaaaaaaa  │
│                  aaaaaaaaaaaa…               │
│                                              │
├──────────────────────────────────────────────┤
│  Nachricht nicht gesendet: der Chat-Dienst   │  ← rot, über dem Feld (S7)
│  ist nicht erreichbar.                       │
│  ┌──────────────────────────────────────┐    │
│  │  Text…                               │    │
│  └──────────────────────────────────────┘    │
│                                  [ Senden ]  │  ← gesperrt bei leerem Text (S6)
└──────────────────────────────────────────────┘
```

**Kopfzeile:** Links steht «◄ Räume». Ein Klick darauf führt zurück zur Raumauswahl, ohne dass die Seite neu geladen wird (5.4). In der Mitte steht der Raumname, rechts der eigene Name. Darunter zeigt die Verbindungsanzeige den Zustand des Streams (5.6).

**Jede Nachricht zeigt Absender und Uhrzeit (S2):** Über jeder Nachricht steht der Absender und die Uhrzeit. Bei fremden Nachrichten ist das der `senderName`, bei eigenen steht «Du». So sieht man bei jeder Nachricht, von wem sie ist. Eigene Nachrichten sind rechtsbündig und haben einen hellblauen Hintergrund. Fremde Nachrichten sind linksbündig und haben einen grauen Hintergrund (5.3).

**Fremder Text ist immer Text:** React rendert `{message.content}` als Textknoten. Aufgrund dessen erscheint `<img src=x onerror=alert(1)>` wörtlich auf dem Bildschirm (5.9).

---

## 5. Verhalten

Jedes der acht Abnahmeszenarien aus Abschnitt 6 ist in diesem Abschnitt begründet:

| Szenario | Begründet in |
|---|---|
| S1 — Frischer Klon, nur das Gateway veröffentlicht Port 8080 | 5.1 |
| S2 — Name, Raum, Verlauf älteste oben, Absender und Uhrzeit | 5.2, 5.3, 5.5 |
| S3 — Zwei Fenster, nach spätestens 2 s, genau einmal, eigen und fremd | 5.2, 5.3, 5.5, 5.7 |
| S4 — Drittes Fenster in Raum B, dann Raumwechsel nach A ohne Neuladen | 5.4 |
| S5 — chat-service neu gestartet | 5.6, 5.7 |
| S6 — `<img>` als Text, lange Wörter, leere Nachricht | 5.9 |
| S7 — chat-service gestoppt, Fehler beim Senden | 5.8 |
| S8 — Kommentare, Namen, README, `.env` und `node_modules` | 5.10 |

### 5.1 Start und Erreichbarkeit (S1)

Nach einem frischen Klon reicht `docker compose up -d --build`. Der Lehrer braucht ausser Docker nichts. Wie man startet, steht in der `README.md` (5.10).

In `docker-compose.yml` hat nur `web-gateway` einen Eintrag unter `ports:`, nämlich `8080:8080`. Alle anderen Dienste (chat-service, batch-writer, RabbitMQ, PostgreSQL, Keycloak) sind nur im internen Docker-Netzwerk erreichbar.

Dies hat zwei Gründe:

- **Same Origin:** Der Browser spricht nur mit `localhost:8080`. Deshalb braucht es kein CORS (3.1).
- **Weniger Angriffsfläche:** Der chat-service, der Broker und die Datenbank sind von aussen nicht direkt erreichbar. Man kommt nur über das Gateway an sie heran.

### 5.2 Name und eigene Absender-ID (S2, S3)

Beim Laden der Seite erzeugt sie einmal eine Zufalls-ID für dieses Fenster:

```js
const senderId = "web-" + crypto.randomUUID();
```

Diese ID und der eingegebene Name liegen nur im Arbeitsspeicher der Seite. Das ist kein Widerspruch zu 1.2, weil nichts im Browser gespeichert wird. Nach einem Neuladen gibt es eine neue ID, und der Name wird neu eingegeben.

**Verworfen: `senderId` gleich dem Namen.** Dann würden zwei Fenster mit dem Namen «Anna» die Nachrichten des anderen jeweils als «eigen» anzeigen. Mit einer Zufalls-ID pro Fenster ist jedes Fenster eindeutig, auch bei gleichem Namen.

**Folge davon:** Nach einem Neuladen hat das Fenster eine neue ID. Die eigenen Nachrichten von vorher erscheinen im Verlauf deshalb als fremd, mit dem eigenen Namen darüber. Das ist gewollt. Dies liegt daran, dass die Seite ohne Anmeldung und ohne Speicher im Browser nicht wissen kann, wer diese Nachrichten früher geschrieben hat.

### 5.3 Betreten eines Raums (S2, S3)

Die Reihenfolge ist bewusst so gewählt:

1. **Liste und Set leeren.** Die angezeigten Nachrichten und das Set aus 5.7 werden geleert.
2. **Stream öffnen.** EventSource auf `/api/stream?roomId=…`. Der Browser hält die Verbindung offen. Ab jetzt werden neue Nachrichten live angezeigt.
3. **Verlauf laden, sobald der Stream offen ist.** Bei `onopen` wird `GET /api/history?roomId=…&limit=50` aufgerufen. Die Antwort wird in die Liste eingefügt.
4. **Doppelte entfernen.** Jede Nachricht, deren `id` schon im Set steht, wird nicht noch einmal eingefügt (5.7).

Die Liste wird immer nach `sentAt` sortiert angezeigt, die älteste oben (S2). So landet eine Live-Nachricht, die vor der Antwort des Verlaufs ankommt, trotzdem an der richtigen Stelle.

Zuerst wird bewusst der Stream geöffnet. Dies liegt daran, dass so in der Lücke zwischen «Stream geöffnet» und «Verlauf geladen» keine Nachricht verloren geht. Eine Nachricht, die zwischen den beiden Schritten ankommt, kommt über den Stream und landet im Set. Eventuell lädt der Verlauf sie auch noch, jedoch wird sie dann von 5.7 abgefangen.

**Verworfen: Verlauf zuerst.** Dann gäbe es zwischen «Verlauf geladen» und «Stream geöffnet» eine Lücke. In dieser Lücke könnte eine Nachricht verschwinden, die weder im Verlauf (zu neu) noch im Stream (zu alt) steht.

**Nach spätestens 2 s (S3):** Eine neue Nachricht kommt über den Stream, nicht über den Verlauf. Das Gateway reicht jede Zeile sofort mit `flush()` weiter (3.3), und der batch-writer liegt nicht auf diesem Weg. Aufgrund dessen ist eine Nachricht in beiden Fenstern weit unter 2 s nach dem Senden sichtbar.

Antwortet `/api/history` mit `503` (Datenbank weg, 3.4), behält die Seite, was sie schon zeigt. Unter der Kopfzeile steht dann in Grau «Verlauf zurzeit nicht verfügbar.». Live-Nachrichten kommen trotzdem an. Beim nächsten `onopen` versucht die Seite es erneut.

### 5.4 Raumwechsel ohne Neuladen (S4)

Klickt der Benutzer auf «◄ Räume» und danach auf einen anderen Raum, passiert alles ohne Neuladen der Seite:

1. Das EventSource des alten Raums wird mit `close()` geschlossen. Ein laufender Neuverbindungs-Timer (5.6) wird gelöscht.
2. Die Liste und das Set werden geleert.
3. Für den neuen Raum läuft 5.3 von vorne ab.

**Antworten zum alten Raum werden verworfen:** Ein Verlauf, der für Raum B angefragt wurde, kann erst ankommen, wenn der Benutzer schon in Raum A ist. Deshalb prüft die Seite bei jeder Antwort und jeder Stream-Nachricht, ob die `roomId` zum aktuellen Raum passt. Passt sie nicht, wird sie verworfen. So steht in Raum A nie eine Nachricht aus Raum B.

Zu jedem Zeitpunkt ist höchstens ein EventSource offen. Im Netzwerk-Tab der Entwicklertools sieht man das daran, dass nach dem Wechsel nur noch ein Stream offen ist.

### 5.5 Nachrichten anzeigen und unterscheiden (S2, S3)

Bei jeder eingehenden Nachricht wird verglichen:

- `message.senderId === senderId` → eigen: rechts, hellblau, darüber «Du» und die Uhrzeit
- sonst → fremd: links, grau, darüber `senderName` und die Uhrzeit

Es gibt keine Antwort vom Server, die sagt «das ist deine Nachricht». Die `senderId` im JSON ist der einzige Wert, mit dem verglichen wird.

Die Uhrzeit kommt aus `sentAt` und wird in Ortszeit angezeigt:

```js
new Date(message.sentAt).toLocaleTimeString("de-CH", { hour: "2-digit", minute: "2-digit" })
```

Aus `2026-12-18T09:15:30.123456Z` wird so in der Schweiz «10:15».

### 5.6 Unterbrechung und Neuverbindung (S5)

EventSource kennt zwei Arten von Fehlern, und die Seite behandelt beide:

**1. Die offene Verbindung bricht ab.** Dann verbindet sich der Browser von selbst neu. Dabei schickt er die letzte empfangene `id:` als `Last-Event-ID` mit, und der Server liefert ab dieser Stelle nach (Spec Live-Zustellung 3.6). In `onerror` ist `readyState` dann `EventSource.CONNECTING`. Die Seite muss nichts tun, ausser die Anzeige umzustellen.

**2. Ein Verbindungsversuch scheitert mit einem Fehler-Status.** Antwortet der Server mit einem Fehler wie 502 oder nicht mit `text/event-stream`, schliesst EventSource für immer. In `onerror` ist `readyState` dann `EventSource.CLOSED`. Genau das passiert bei S5: Der chat-service startet noch, das Gateway antwortet 502 (3.7), und ohne eigene Behandlung wäre die Seite tot. Deshalb öffnet die Seite nach **2 Sekunden** selbst ein neues EventSource. Scheitert auch dieses, wartet sie wieder 2 Sekunden und versucht es erneut, bis es klappt.

Ein neues EventSource schickt keine `Last-Event-ID` mit. Das macht jedoch nichts, weil nach jedem `onopen` der Verlauf neu geladen wird und das Set Doppelte abfängt.

Was die Seite dabei anzeigt:

- Oben rechts zeigt eine kleine Anzeige den Zustand des Streams.
- Bei `onerror` steht «Verbindung unterbrochen, verbinde neu…» in Grau.
- Bei `onopen` steht «verbunden» in Grün.

Nach **jedem** `onopen` wird der Verlauf neu geladen, egal ob der Browser oder die Seite neu verbunden hat. So wird der Fall abgefangen, dass der chat-service neu gestartet wurde und seine Liste leer ist (Spec Live-Zustellung 3.6). Was der Stream nicht mehr kennt, steht in der Datenbank. Doppelte, die durch die Überlappung entstehen, werden von 5.7 entfernt.

```js
source.onerror = () => {
  setStatus("unterbrochen");
  if (source.readyState === EventSource.CLOSED) {
    retryTimer = setTimeout(openStream, 2000); // Browser gibt auf, wir öffnen selbst neu
  }
  // bei CONNECTING verbindet der Browser von selbst neu
};
```

### 5.7 Doppelte erkennen (S3, S5, Pflichttest «nach einer Neuverbindung keine Doppelten»)

Die Seite hält ein `Set<string>` mit den IDs aller angezeigten Nachrichten.

- Kommt eine Nachricht aus dem Verlauf, deren `id` schon im Set steht: **nicht einfügen**.
- Kommt eine Nachricht aus dem Stream, deren `id` schon im Set steht: **nicht einfügen**.
- Kommt eine Nachricht, deren `id` nicht im Set steht: **einfügen** und die ID ins Set aufnehmen.

Das Set wächst, bis der Raum verlassen wird. Danach wird es geleert. Eine Obergrenze gibt es nicht, weil 50 Nachrichten aus dem Verlauf plus die Live-Nachrichten in einer Sitzung unter 1000 bleiben.

**Warum das genügt und nicht der Server dedupliziert:** Der Server (Spec Live-Zustellung 3.6) liefert pro Verbindung keine Doppelten. Die Doppelten entstehen an der Grenze zwischen Verlauf und Stream, und diese Grenze kennt nur die Seite. Der Server weiss nicht, was die Seite schon anzeigt.

Die Logik steht in einer eigenen Funktion ohne Browser-Abhängigkeit. So kann der Pflichttest sie direkt prüfen (Abschnitt 6, «Automatische Tests»).

### 5.8 Fehler beim Senden (S7)

Während der Request läuft, ist der «Senden»-Knopf gesperrt. So kann der Benutzer dieselbe Nachricht nicht zweimal abschicken. Danach zeigt die Seite je nach Ergebnis einen eigenen Text an. Den Körper der Antwort liest sie nicht aus.

| Ergebnis | Was die Seite zeigt | Text im Feld |
|---|---|---|
| 202 | Feld leeren, Fehlermeldung entfernen | geleert |
| 400 | «Nachricht darf nicht leer sein.» in Rot über dem Eingabefeld | bleibt |
| 502 (chat-service weg) | «Nachricht nicht gesendet: der Chat-Dienst ist nicht erreichbar.» in Rot | bleibt |
| 503 (Broker weg) | «Nachricht nicht gesendet: der Broker ist nicht erreichbar.» in Rot | bleibt |
| anderer Status | «Nachricht nicht gesendet: unbekannter Fehler.» in Rot | bleibt |
| Netzwerkfehler (Gateway weg) | «Verbindung zum Server nicht möglich.» in Rot | bleibt |

**502 und Netzwerkfehler sind zwei verschiedene Fälle:** Bei 502 erreicht der Browser das Gateway, nur das Gateway erreicht den chat-service nicht. Bei einem Netzwerkfehler ist jedoch das Gateway selbst weg, und `fetch` wirft eine Exception, ohne dass ein Status zurückkommt.

Der Text bleibt im Feld, damit der Benutzer ihn nicht neu schreiben muss. Nach der Antwort ist «Senden» wieder verfügbar. Er kann also den Fehler lesen, warten, bis das Problem behoben ist, und danach einfach nochmal auf «Senden» drücken.

### 5.9 Fremder Text, lange Wörter und leere Nachrichten (S6, Pflichttest «fremder Text erscheint als Text»)

**`<img src=x onerror=alert(1)>` als Text:** React rendert `{message.content}` als Textknoten. Der Browser zeigt die Zeichen deshalb wörtlich an und baut kein `<img>`-Element daraus. Aufgrund dessen wird `onerror` nie ausgeführt, und es erscheint kein Alert. `dangerouslySetInnerHTML` und `innerHTML` werden nirgends verwendet (S8). So kann ein anderer Benutzer keinen Code in fremden Fenstern ausführen. Ein automatischer Test prüft das (Abschnitt 6, «Automatische Tests»).

**2000 Zeichen ohne Leerzeichen:** Auf dem Nachrichtenbereich liegt die CSS-Regel `overflow-wrap: anywhere`. Diese bricht das Wort am Rand um, statt die Breite des Containers zu sprengen.

**Leere Nachricht:** Der «Senden»-Knopf ist `disabled`, solange `input.value.trim() === ""` ist. Der Benutzer kann ihn also nicht drücken. Zudem lehnt der Server die Nachricht mit `@NotBlank` und 400 ab. Das ist die zweite Verteidigungslinie.

### 5.10 Quelltext und Repository (S8)

- **Kommentare:** Über jeder React-Komponente und jeder Java-Klasse, die neu ist oder geändert wurde, steht ein kurzer Kommentar, was sie macht und warum.
- **Sprechende Namen:** Variablen, Funktionen und Komponenten heissen so, wie das, was sie tun, zum Beispiel `openStream`, `loadHistory`, `seenIds`, `MessageList`. Keine Namen wie `data2` oder `x`.
- **README:** Die `README.md` im Wurzelverzeichnis beschreibt Schritt für Schritt, wie man den Stack nach einem frischen Klon startet (inklusive `.env`), unter welcher Adresse die Seite erreichbar ist und mit welchen Befehlen man die Tests ausführt.
- **Nicht im Repo:** `.env` und `node_modules` stehen in der `.gitignore`. Die `.env` enthält Passwörter, und `node_modules` wird bei jedem Build neu erzeugt.

### 5.11 Was die Seite nicht weiss

Die Seite weiss nicht, ob eine Nachricht in der Datenbank steht. Sie weiss auch nicht, ob der batch-writer schreibt. Sie sendet, liest und zeigt an. Der Rest ist Sache der Backends.

---

## 6. Abnahmekriterien

Alle Schritte werden im Browser und in PowerShell ausgeführt. Der Stack läuft unter `localhost:8080`.

Alle Nachrichten werden von Hand im Browser gesendet, so wie jemand, der den Chat zum ersten Mal benutzt. PowerShell braucht man nur für `docker compose` und `git`.

### S1 — Frischer Klon, nur das Gateway veröffentlicht Port 8080

**Prüfung:** Das Repository frisch klonen, die Schritte aus der `README.md` ausführen und den Stack starten. Danach die veröffentlichten Ports anschauen.

```powershell
docker compose up -d --build
docker compose ps --format "table {{.Service}}\t{{.Ports}}"
```

**Erwartet:**

- Alle Dienste laufen.
- Nur bei `web-gateway` steht ein veröffentlichter Port: `0.0.0.0:8080->8080/tcp`. Bei allen anderen Diensten steht kein `->`, also nur interne Ports oder gar nichts.
- `http://localhost:8080` zeigt den Startbildschirm mit dem Namensfeld und den Räumen «Allgemein» und «Entwicklung».

### S2 — Name eingeben, Raum wählen, Verlauf älteste oben

**Prüfung:**

1. In Fenster 2 `localhost:8080` öffnen und prüfen, dass die Räume bei leerem Namensfeld gesperrt sind.
2. Den Namen «S2» eingeben, «Allgemein» wählen und drei Nachrichten senden: «Nachricht 1», «Nachricht 2», «Nachricht 3».
3. Einige Sekunden warten, bis der batch-writer sie geschrieben hat.
4. In Fenster 1 `localhost:8080` öffnen, den Namen «Prüfer» eingeben und auf «Allgemein» klicken.

**Erwartet:**

- Solange das Namensfeld leer ist, lassen sich die Räume nicht anklicken.
- Nach dem Klick auf «Allgemein» erscheint der Chat-Screen.
- Der Verlauf zeigt die drei Nachrichten, die älteste oben: «Nachricht 1», darunter «Nachricht 2», darunter «Nachricht 3».
- Über jeder Nachricht stehen der Absender «S2» und die Uhrzeit.

### S3 — Zwei Fenster, eigene und fremde Nachrichten

**Prüfung:** Zwei Browser-Fenster öffnen, beide im Raum «Allgemein». In Fenster 1 den Namen «Anna» eingeben, in Fenster 2 «Ben». Danach sendet jedes Fenster drei Nachrichten.

**Erwartet:**

- Jede Nachricht erscheint nach spätestens 2 Sekunden in beiden Fenstern.
- Jede Nachricht erscheint genau einmal, keine fehlt und keine steht doppelt.
- In Fenster 1 stehen Annas Nachrichten rechts mit «Du», Bens Nachrichten links mit «Ben».
- In Fenster 2 ist es genau umgekehrt.

### S4 — Drittes Fenster in Raum B, dann Raumwechsel nach A ohne Neuladen

**Prüfung:** Während S3 ein drittes Fenster öffnen, den Namen «Carla» eingeben und den Raum «Entwicklung» wählen. Danach in diesem Fenster auf «◄ Räume» klicken und «Allgemein» wählen, ohne die Seite neu zu laden.

**Erwartet:**

- Solange das dritte Fenster in «Entwicklung» ist, zeigt es keine der Nachrichten aus S3.
- Nach dem Wechsel zu «Allgemein» zeigt es die Nachrichten aus S3 im Verlauf, die älteste oben.
- Eine neue Nachricht aus Fenster 1 erscheint danach auch im dritten Fenster.
- Die Seite wurde nicht neu geladen: Der Name «Carla» steht noch in der Kopfzeile, und im Netzwerk-Tab ist nur ein Stream offen.

### S5 — chat-service neu gestartet: keine Doppelten, keine Lücken

**Prüfung:** Fenster 1 und Fenster 2 sind im Raum «Allgemein». `docker compose restart chat-service` ausführen. Während des Neustarts in Fenster 2 eine Nachricht eingeben und so lange auf «Senden» drücken, bis es klappt. Danach gleich eine zweite Nachricht senden.

```powershell
docker compose restart chat-service
```

**Erwartet:**

- Während des Neustarts zeigen beide Fenster «Verbindung unterbrochen, verbinde neu…» in Grau.
- Solange der chat-service noch startet, zeigt Fenster 2 beim Senden «Nachricht nicht gesendet: der Chat-Dienst ist nicht erreichbar.», und der Text bleibt im Feld.
- Sobald der chat-service wieder läuft, wechseln beide Anzeigen von selbst zu «verbunden» in Grün, ohne Neuladen.
- Beide Nachrichten erscheinen in beiden Fenstern genau einmal.
- Die Nachrichten von vor dem Neustart stehen immer noch da, keine fehlt und keine steht doppelt.

### S6 — Fremder Text, lange Wörter und leere Nachrichten

**Prüfung a:** Zwei Fenster im Raum «Allgemein». In Fenster 2 `<img src=x onerror=alert(1)>` eintippen und senden.

**Erwartet a:** In beiden Fenstern steht der Text `<img src=x onerror=alert(1)>` wörtlich. Es erscheint kein Bild und kein Alert.

**Prüfung b:** 2000 «a» in die Zwischenablage kopieren, in Fenster 2 ins Eingabefeld einfügen und senden.

```powershell
"a" * 2000 | Set-Clipboard
```

**Erwartet b:** Der Text bricht am rechten Rand um, und die Seite wird nicht gesprengt. Es gibt keinen horizontalen Scrollbalken.

**Prüfung c:** Den «Senden»-Knopf drücken, wenn der Text leer ist oder nur aus Leerzeichen besteht.

**Erwartet c:** Der Knopf ist `disabled`, und der Klick hat keine Wirkung. Es geht kein Request an den Server.

### S7 — chat-service gestoppt, Text bleibt im Feld

**Prüfung:** `docker compose stop chat-service` ausführen. Danach im Browser einen Text eingeben und auf «Senden» drücken.

```powershell
docker compose stop chat-service
# Im Browser: Text eingeben, Senden drücken, Fehlermeldung und Text prüfen
docker compose start chat-service
```

**Erwartet:**

- Über dem Eingabefeld erscheint in Rot: «Nachricht nicht gesendet: der Chat-Dienst ist nicht erreichbar.»
- Der Text bleibt im Eingabefeld.
- «Senden» ist wieder verfügbar.
- Nach `docker compose start chat-service` klappt das Senden wieder mit demselben Text.

### S8 — Quelltext und Repository

**Prüfung:** Den Quelltext von `web-ui/src/`, `web-gateway/src/` und das Repository überprüfen.

**Erwartet:**

| Check | Befehl | Erwartet |
|---|---|---|
| Kommentare über jeder Komponente und Klasse | von Hand, Datei für Datei | vorhanden |
| Sprechende Namen | von Hand, Datei für Datei | keine Namen wie `x` oder `data2` |
| README sagt, wie man startet | `Get-Content README.md` | Startbefehl, `.env` und Adresse beschrieben |
| `.env` nicht im Repo | `git ls-files \| Select-String '(^\|/)\.env$'` | keine Ausgabe |
| `node_modules` nicht im Repo | `git ls-files \| Select-String 'node_modules'` | keine Ausgabe |
| Kein `dangerouslySetInnerHTML` | `git grep -n "dangerouslySetInnerHTML" -- web-ui/src` | keine Ausgabe |
| Kein `innerHTML` | `git grep -n "innerHTML" -- web-ui/src` | keine Ausgabe |
| `overflow-wrap: anywhere` vorhanden | `git grep -n "overflow-wrap" -- web-ui/src` | mindestens eine Zeile |
| Kein CORS-Header im Gateway | `git grep -n "Access-Control" -- web-gateway/src` | keine Ausgabe |

### Zusätzlich: Automatische Tests (kein Abnahmeszenario)

Die Maven- und Vitest-Tests sind kein Szenario aus dem Blatt, sollen aber trotzdem grün sein. Die Befehle stehen auch in der `README.md`, so wie es das Blatt verlangt.

```powershell
# Backend-Tests, wie in Bewertung 1 und 2
.\mvnw clean test

# Frontend-Tests in einem Container, auf dem Rechner braucht es kein Node
docker run --rm -v "${PWD}/web-ui:/app" -w /app node:22 sh -c "npm ci && npx vitest run"
```

**Erwartet:** Beide Läufe sind grün, Maven meldet `BUILD SUCCESS`.

Die Backend-Tests laufen bewusst nicht in einem Container. Dies liegt daran, dass die Integrationstests RabbitMQ mit Testcontainers starten. In einem `docker run maven …` gibt es jedoch kein Docker, und die Tests würden scheitern.

**Die zwei Pflichttests aus Teil D** laufen mit Vitest und React Testing Library (jsdom):

| Pflichttest | Was er prüft | Begründet in |
|---|---|---|
| Fremder Text erscheint als Text | Eine Nachricht mit `content: "<img src=x onerror=alert(1)>"` wird gerendert. Der Test findet genau diesen Text auf der Seite, und im gerenderten Bereich gibt es kein `<img>`-Element. | 5.9 |
| Nach einer Neuverbindung keine Doppelten | Zuerst kommen Nachrichten aus dem Stream und aus dem Verlauf. Danach wird eine Neuverbindung nachgestellt: Der Verlauf kommt noch einmal, mit denselben und einer neuen Nachricht. Der Test prüft, dass jede `id` genau einmal angezeigt wird und die neue Nachricht dazugekommen ist. | 5.6, 5.7 |

---

## 7. Extras

Es gibt keine Extras. Die Aufgabe ist der Chat mit zwei Räumen. Alles, was darüber hinausgeht, ist Abstraktion, die niemand prüft und die nur zusätzliche Fehlerquellen erzeugt.
