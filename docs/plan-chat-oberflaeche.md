# Umsetzungsplan — Chat-Oberfläche (web-ui)

**Spezifikation:** [`spec-chat-oberflaeche.md`](spec-chat-oberflaeche.md)

Jeder Schritt ist so klein, dass man ihn in einer Lektion mitlesen kann. Zudem hat jeder Schritt einen Test, der ihn belegt, und wird ein Commit.

---

## Globale Vorgaben

Diese Vorgaben gelten für jeden Schritt. Deshalb stehen sie nicht in jedem Auftrag einzeln.

**Für alle Module:**

- Code auf Englisch, alles andere auf Deutsch. Über jeder Klasse, jeder Methode und jeder React-Komponente steht ein Kommentar, der erklärt, *warum* sie existiert.
- Keine verschachtelten Aufrufe. Ein Ergebnis pro Zeile in eine benannte Variable. Das gilt auch in Tests und auch im JavaScript-Code.
- Sprechende Namen, zum Beispiel `openStream`, `loadHistory`, `seenIds`. Keine Namen wie `x` oder `data2`.
- Keine Vorrats-Abstraktionen. Kein Interface mit einer einzigen Implementierung, keine Hilfsklasse «für später».
- Keine Geheimnisse im Repository. Neue Variablen kommen mit Beispielwert in `.env.example`.
- Kein Port-Mapping ausser `8080:8080` beim `web-gateway` in `docker-compose.yml`.
- Alle Befehle laufen in PowerShell im Wurzelverzeichnis. `-Dtest=…` steht in Anführungszeichen, weil PowerShell sonst Kommas und Punkte darin zerlegt.

**Für chat-service und web-gateway (Java):**

- Java 21, Spring Boot 3.5.16, Spring MVC (`spring-boot-starter-web`). Kein WebFlux.
- Keine Streams (`.stream()`, `Collectors`, `.forEach(`).
- Lombok nur für `@Slf4j` und `@RequiredArgsConstructor`. Datenklassen sind `record`.
- Tests mit RabbitMQ verwenden Testcontainers mit `rabbitmq:3.13-management`. Tests mit PostgreSQL verwenden Testcontainers mit `postgres:16-alpine`, demselben Abbild wie der Dienst `postgres` in `docker-compose.yml`. Docker Desktop muss laufen.
- Tests im web-gateway, die einen chat-service brauchen, verwenden den `HttpServer` aus dem JDK, so wie `KeycloakProxyControllerTest`. Kein WireMock, keine neue Abhängigkeit.

**Für die web-ui (JavaScript):**

- React mit Funktionskomponenten, gebaut mit Vite, getestet mit Vitest, React Testing Library und jsdom.
- JavaScript (`.js` und `.jsx`), kein TypeScript. Dies liegt daran, dass die Seite klein ist und TypeScript nur zusätzliche Einstellungen bringt, die niemand prüft.
- Nirgends `dangerouslySetInnerHTML` oder `innerHTML` (Spec 5.9).
- Nichts in localStorage, sessionStorage, IndexedDB oder Cookies (Spec 1.2).
- Auf dem Rechner gibt es kein Node. Alles mit Node läuft in einem Container:

```powershell
docker run --rm -v "${PWD}/web-ui:/app" -w /app node:22 sh -c "npm ci && npx vitest run"
```

- Die Zeitzone setzt die Setup-Datei der Tests selbst auf `Europe/Zurich` (Schritt 6). Der Container läuft sonst in UTC, und der Test für die Uhrzeit würde «09:15» statt «10:15» sehen (Spec 5.5). So funktioniert derselbe Befehl in Spec, Plan und README, ohne `-e TZ`.

---

## Warum diese Reihenfolge

Zuerst kommt das Backend, weil die Seite ohne funktionierenden Vertrag nichts zeigen kann. Im Backend beginnt der Plan beim chat-service (Schritt 1 und 2). Dort lässt sich der Verlauf ohne Gateway und ohne Browser prüfen, und die Tests laufen gegen ein echtes PostgreSQL.

Danach kommt das Gateway, und zwar in drei Schritten. Zuerst die Sicherheit (Schritt 3), weil ohne sie jeder weitere Test mit 401 scheitert. Danach die einfachen Weiterleitungen mit dem 502 (Schritt 4). Der Stream bekommt einen eigenen Schritt (Schritt 5), weil er die riskanteste Stelle ist: Mit `retrieve().body(…)` statt `exchange(…)` würde er nie ankommen, und ohne `Last-Event-ID` wäre das Nachholen aus Bewertung 2 tot, ohne dass es jemand merkt.

Erst dann kommt die web-ui. Dort beginnt der Plan wieder mit dem Teil, der sich ohne Browser und ohne Server prüfen lässt: das Erkennen der Doppelten (Schritt 6). Danach eine einzelne Nachricht (Schritt 7), das Senden (Schritt 8), Stream und Verlauf (Schritt 9) und zuletzt die Bildschirme (Schritt 10). Am Schluss kommt alles in den Stack (Schritt 11), und die Szenarien laufen von Hand (Schritt 12).

Umgekehrt, also mit der Seite anfangen, wäre verlockend, weil man dann schnell etwas im Browser sieht. Jedoch würde man dann das Backend über die Seite testen, und ein Fehler wäre schwer zu finden: Liegt er in der Seite, im Gateway oder im chat-service?

---

## Schritt 1 — chat-service: Den Verlauf aus der Datenbank lesen

**Ziel:** Eine Klasse im chat-service liest die neuesten Nachrichten eines Raums aus der Tabelle `message` und gibt sie mit der ältesten oben zurück.

**Warum hier:** Das ist der Kern von Spec 3.4 und lässt sich ohne HTTP, ohne Gateway und ohne Broker prüfen. Ob «die neuesten 50, aber älteste oben» stimmt, sieht man hier mit einer einzigen Abfrage.

**KI-Auftrag im Wortlaut:**

> Lies `CLAUDE.md`, die Globalen Vorgaben in `docs/plan-chat-oberflaeche.md` und in `docs/spec-chat-oberflaeche.md` den Abschnitt 3.4. Lies in `docs/spec-batch-writer.md` den Abschnitt 4.1 mit der Tabelle `message`. Lies die vorhandene Klasse `ChatMessage` im chat-service.
>
> Arbeite im Modul `chat-service`, neues Paket `ch.benedict.m321.chatservice.history`.
>
> 1. In `chat-service/pom.xml` die Abhängigkeiten `spring-boot-starter-jdbc` und `postgresql` ergänzen, für Tests `org.testcontainers:postgresql`. Kein JPA, kein Flyway. Der chat-service schreibt nichts und legt keine Tabelle an. Das macht nur der batch-writer.
> 2. Klasse `MessageHistoryRepository` (`@Repository`, `@RequiredArgsConstructor`) mit dem `JdbcTemplate` von Spring Boot. Methode `List<ChatMessage> findLatest(UUID roomId, int limit)`:
>    - Abfrage `SELECT id, room_id, sender_id, sender_name, content, sent_at FROM message WHERE room_id = ? ORDER BY sent_at DESC LIMIT ?`,
>    - jede Zeile in eine `ChatMessage` umwandeln. `sent_at` mit `getObject("sent_at", OffsetDateTime.class)` lesen und in einer eigenen Zeile mit `toInstant()` umwandeln, damit die Mikrosekunden erhalten bleiben,
>    - die Liste danach mit `Collections.reverse` umdrehen, sodass die älteste oben steht.
>
>    Erkläre im Kommentar in zwei Sätzen, warum zuerst `DESC` und dann umgedreht wird: Mit `ASC LIMIT` käme man an die ältesten 50 des Raums, nicht an die neuesten.
>
>    Verwende `ChatMessage` als Rückgabetyp. Sie hat genau die sechs Felder des Vertrags, `sentAt` als `Instant`. An `ChatMessage` wird nichts geändert.
>
> Schreib dazu `MessageHistoryRepositoryIntegrationTest` mit Testcontainers-PostgreSQL, ohne RabbitMQ. Der Test legt die Tabelle selbst mit dem `CREATE TABLE` aus Spec batch-writer 4.1 an, weil der chat-service keine Migration hat. Fälle:
> - 60 Nachrichten in Raum A mit aufsteigender `sent_at`: `findLatest(A, 50)` liefert genau 50, und zwar die Nachrichten 11 bis 60, die älteste oben,
> - 3 Nachrichten in Raum B stören Raum A nicht,
> - ein Raum ohne Nachrichten liefert eine leere Liste,
> - eine `sent_at` mit Mikrosekunden, zum Beispiel `2026-12-18T09:15:30.123456Z`, kommt genau so wieder heraus.

**Test:**

```powershell
.\mvnw -pl chat-service test "-Dtest=MessageHistoryRepositoryIntegrationTest"
```

Erwartet: 4 Tests, alle grün.

Gegenprobe: `Collections.reverse` vorübergehend auskommentieren. Dann muss der Test mit den 60 Nachrichten rot werden, weil die neueste oben steht. Danach zurückstellen.

**Geprüft und korrigiert:**

- `.\mvnw -pl chat-service test "-Dtest=MessageHistoryRepositoryIntegrationTest"`: 4 Tests, alle grün.
- Gegenprobe ohne `Collections.reverse`: 2 Tests rot. Beim Test mit den 60 Nachrichten stand «Nachricht 60» oben statt «Nachricht 11». Zudem wurde `ignoresMessagesOfOtherRooms` rot, weil A2 und A1 vertauscht waren. Die Zeile ist wieder zurückgestellt.
- Danach alle Tests des chat-service: 37 bestehende Tests rot, mit «Failed to configure a DataSource: 'url' attribute is not specified». Mit `spring-boot-starter-jdbc` baut Spring beim Start eine DataSource, und dafür braucht die Autokonfiguration eine URL. Die kam laut Plan aber erst in Schritt 2. Deshalb ist der yml-Block vorgezogen, siehe «Änderungen nach dem Push». Danach waren alle 45 Tests grün, 41 alte und 4 neue.
- `sent_at` wird mit `getObject(…, OffsetDateTime.class)` gelesen, nicht mit `getTimestamp`. So gibt es keinen Umweg über `java.sql.Timestamp`, der von der Zeitzone der JVM abhängt. Den Kommentar in `MessageHistoryRepository` habe ich entsprechend präzisiert.
- `@JdbcTest` rollt jeden Test zurück, bei PostgreSQL auch das `CREATE TABLE`. Deshalb scheitert der zweite Test nicht mit «relation already exists». Mit `@SpringBootTest` würde er genau daran scheitern, und zudem würde der ganze Kontext mit RabbitMQ starten.

---

## Schritt 2 — chat-service: `GET /history`, auch ohne Datenbank

**Ziel:** Der chat-service hat einen Endpunkt `GET /history?roomId=…&limit=50`. Er startet und stellt live zu, auch wenn PostgreSQL fehlt. `/history` antwortet dann schnell mit 503.

**Warum hier:** Das Lesen ist in Schritt 1 geprüft. Jetzt kommt HTTP dazu. Zudem ist das die Stelle, an der S5 aus Bewertung 2 kaputtgehen könnte: Startet der chat-service nicht mehr ohne Datenbank, ist der Live-Weg ohne Datenbank tot. Das muss geprüft sein, bevor der Dienst in den Stack kommt.

**KI-Auftrag im Wortlaut:**

*Dieser Auftrag gilt mit der Änderung (Schritt 1 und 2) unter «Änderungen nach dem Push». Punkt 3 ist schon in Schritt 1 erledigt, und die zwei Tests schreiben ihre Daten wirklich in die Datenbank.*

> Lies `CLAUDE.md`, die Globalen Vorgaben in `docs/plan-chat-oberflaeche.md` und in `docs/spec-chat-oberflaeche.md` den Abschnitt 3.4 ganz, vor allem «Der chat-service startet auch ohne Datenbank». Lies die vorhandenen Klassen `StreamController` und `ChatServiceApplicationTest`.
>
> 1. Klasse `HistoryController` im Paket `ch.benedict.m321.chatservice.history` mit `@GetMapping("/history")`, `@RequestParam UUID roomId` und `@RequestParam(defaultValue = "50") int limit`. Er ruft `findLatest` auf und gibt die Liste als JSON zurück. Eine `roomId`, die keine UUID ist, ergibt von Spring selbst 400, gleich wie beim Stream. Dafür ist kein eigener Code nötig.
> 2. Fängt der Controller eine `DataAccessException`, antwortet er mit 503, `Content-Type: text/plain` und dem Text «Verlauf nicht verfügbar.». Protokolliere den Fehler einmal mit `log.warn`.
> 3. In `chat-service/src/main/resources/application.yml` die Verbindung zur Datenbank mit denselben Variablen wie beim batch-writer (Spec batch-writer 5.1), jede mit Vorgabewert, und drei Einstellungen, jede mit ihrem Grund als Kommentar:
>
>    ```yaml
>    spring:
>      datasource:
>        url: jdbc:postgresql://${POSTGRES_HOST:localhost}:${POSTGRES_PORT:5432}/${POSTGRES_DB:chat}
>        username: ${POSTGRES_USER:chat}
>        password: ${POSTGRES_PASSWORD:}
>        hikari:
>          initialization-fail-timeout: -1
>          connection-timeout: 2000
>      sql:
>        init:
>          mode: never
>    ```
>
>    - `initialization-fail-timeout: -1`: Der Verbindungs-Pool startet auch, wenn die Datenbank beim Start fehlt.
>    - `connection-timeout: 2000`: Ohne diese Einstellung wartet `/history` bei fehlender Datenbank 30 Sekunden, bevor der 503 kommt. So lange würde die Seite auf den Verlauf warten.
>    - `mode: never`: Spring versucht beim Start kein SQL-Skript auszuführen.
>
> `ChatServiceApplicationTest` startet ohne RabbitMQ und ohne Datenbank und muss grün bleiben. Passe seinen Kommentar an: Er muss jetzt auch erklären, warum der Start ohne Datenbank gelingt.
>
> Schreib dazu `HistoryControllerIntegrationTest` (`@SpringBootTest(webEnvironment = RANDOM_PORT)`, Testcontainers-PostgreSQL und Testcontainers-RabbitMQ). Der Dienst würde zwar auch ohne Broker starten, wie `ChatServiceApplicationTest` zeigt. Jedoch wäre das Log dann voller Fehlversuche beim Verbinden, und ein echter Fehler wäre darin schwer zu finden. Die Tabelle legt der Test wie in Schritt 1 selbst an. Fälle:
> - 3 Nachrichten in Raum A: `GET /history?roomId=A` liefert 200 und ein JSON-Array mit 3 Einträgen, die älteste oben. Jeder Eintrag hat genau die sechs Felder aus Spec 3.4, `sentAt` als ISO-8601 mit Mikrosekunden,
> - unbekannte `roomId`: 200 mit `[]`,
> - `roomId=abc`: 400.
>
> Und `HistoryWithoutDatabaseIntegrationTest`: `@SpringBootTest(webEnvironment = RANDOM_PORT)` mit Testcontainers-RabbitMQ, aber **ohne** Datenbank. Die Datenbank-URL zeigt auf einen Port, auf dem nichts läuft. Fälle:
> - die Anwendung startet,
> - `GET /history?roomId=…` antwortet mit 503 und «Verlauf nicht verfügbar.», und zwar in weniger als 5 Sekunden (Zeit im Test messen),
> - eine Nachricht per `POST /messages` kommt trotzdem live über `GET /stream` an. Verwende dafür `SseTestClient` aus dem Testordner.

**Test:**

```powershell
.\mvnw -pl chat-service test "-Dtest=HistoryControllerIntegrationTest,HistoryWithoutDatabaseIntegrationTest,ChatServiceApplicationTest"
.\mvnw -pl chat-service test
```

Erwartet: Die neuen Tests sind grün. Danach sind auch alle bisherigen Tests des chat-service grün.

Gegenprobe: Das Abfangen der `DataAccessException` vorübergehend entfernen. Dann muss `HistoryWithoutDatabaseIntegrationTest` rot werden, weil 500 statt 503 kommt. Danach zurückstellen.

**Geprüft und korrigiert:**

---

## Schritt 3 — web-gateway: `/api/…` und `/error` ohne Token

**Ziel:** Die drei `/api/…`-Pfade und `/error` gehen ohne Token durch. Alles andere verlangt weiterhin ein Token.

**Warum hier:** Ohne diese Änderung lehnt das Gateway jeden Aufruf mit 401 ab, und kein Test der nächsten Schritte könnte etwas zeigen. Zudem gibt es eine Falle, die man erst mit einem echten Port sieht: Antwortet das Gateway selbst mit einem Fehler, leitet Spring intern auf `/error` weiter. Ist `/error` geschützt, bekommt der Browser 401 statt des eigentlichen Fehlers.

**KI-Auftrag im Wortlaut:**

> Lies `CLAUDE.md`, die Globalen Vorgaben in `docs/plan-chat-oberflaeche.md` und in `docs/spec-chat-oberflaeche.md` den Abschnitt 3.7. Lies `SecurityConfig.java` im web-gateway und die vorhandenen Tests des web-gateway.
>
> In `SecurityConfig` ist schon einiges so, wie die Spec es verlangt. Ändere daran nichts:
> - Die statischen Pfade sind in Zeile 41 schon freigegeben.
> - CSRF ist in Zeile 56 schon ganz ausgeschaltet (`csrf.disable()`).
>
> 1. Vor `anyRequest().authenticated()` (heute Zeile 42) eine neue Regel mit `permitAll()` für `/api/messages`, `/api/stream` und `/api/history`.
> 2. Zusätzlich `/error` mit `permitAll()` freigeben. Erkläre im Kommentar in zwei Sätzen, warum: Antwortet das Gateway selbst mit einem Fehler, zum Beispiel 400 bei einer ungültigen `roomId`, leitet Spring intern auf `/error` weiter. Fällt `/error` unter `anyRequest().authenticated()`, bekommt der Browser 401 statt 400.
>
> `anyRequest().authenticated()` bleibt für alles andere bestehen.
>
> Schreib dazu `PublicApiSecurityTest` mit `@SpringBootTest(webEnvironment = RANDOM_PORT)` und echten HTTP-Aufrufen, nicht mit MockMvc. Dies liegt daran, dass MockMvc die interne Weiterleitung auf `/error` nicht macht und die Falle aus Punkt 2 dort nicht auftritt. Fälle:
> - `GET /api/history?roomId=…` ohne Token: nicht 401 und nicht 403,
> - `POST /api/messages` ohne Token: nicht 401 und nicht 403,
> - `GET /api/stream?roomId=…` ohne Token: nicht 401 und nicht 403,
> - ein bestehender geschützter Pfad ohne Token: weiterhin 401.
>
> Die Weiterleitungen gibt es erst ab Schritt 4. Heute antworten die drei `/api/…`-Pfade deshalb mit 404. Auch dieser 404 geht über `/error`. Ohne Punkt 2 wären die drei Tests also schon heute rot, mit 401 statt 404.

**Test:**

```powershell
.\mvnw -pl web-gateway test "-Dtest=PublicApiSecurityTest"
.\mvnw -pl web-gateway test
```

Erwartet: 4 Tests grün, danach alle Tests des web-gateway grün.

Gegenprobe 1: Die Zeile mit den drei `/api/…`-Pfaden vorübergehend entfernen. Dann müssen die drei `/api/…`-Tests mit 401 rot werden.

Gegenprobe 2: `/error` vorübergehend wieder aus dem `permitAll()` nehmen. Dann müssen die drei `/api/…`-Tests ebenfalls mit 401 rot werden, weil der 404 über `/error` läuft.

Danach beides zurückstellen.

**Geprüft und korrigiert:**

- `.\mvnw -pl web-gateway test "-Dtest=PublicApiSecurityTest"`: 4 Tests, alle grün. Die drei `/api/…`-Pfade antworten heute mit 404, weil es die Weiterleitungen erst ab Schritt 4 gibt. Das habe ich mit einer vorübergehenden Ausgabe im Test nachgesehen.
- Gegenprobe 1 ohne die Zeile mit den drei `/api/…`-Pfaden: 3 Tests rot, mit 401.
- Gegenprobe 2 ohne `/error` im `permitAll()`: ebenfalls 3 Tests rot, mit 401, obwohl die drei `/api/…`-Pfade selbst noch freigegeben sind. Der Weg dorthin: Es gibt keinen Handler, also ruft Spring `sendError(404)` auf. Tomcat leitet intern auf `/error` weiter, und die Anfrage läuft ein zweites Mal durch die Security, diesmal mit dem Typ `ERROR`. `/error` fällt unter `anyRequest().authenticated()`, und der Entry Point antwortet mit 401. MockMvc macht diese Weiterleitung nicht, darum braucht der Test `RANDOM_PORT`.
- Danach alle Tests des web-gateway: 14 Tests, alle grün.
- `otherPathsStillNeedToken` prüft bewusst `/api/me` und keinen erfundenen Pfad. `/api/me` ist der nächste Nachbar mit demselben Präfix `/api/`. Er zeigt, ob ein zu breites Muster wie `/api/**` etwas Geschütztes mit freigibt.
- `sendingNeedsNoTokenAndNoCsrfToken` hält eine Voraussetzung fest, die schon besteht: `csrf.disable()` in Zeile 56. Der Test wird rot, sobald CSRF wieder eingeschaltet wird. Dann kommt 403 vom `CsrfFilter`, und zwar vor der Autorisierung, sodass auch das `permitAll()` nicht hilft.

---

## Schritt 4 — web-gateway: Senden und Verlauf weiterleiten, 502 wenn der chat-service fehlt

**Ziel:** `POST /api/messages` und `GET /api/history` gehen an den chat-service und kommen unverändert zurück. Ist der chat-service nicht erreichbar, antwortet das Gateway mit 502.

**Warum hier:** Die Sicherheit ist geprüft. Jetzt kommen die zwei einfachen Weiterleitungen, bei denen RestClient mit `retrieve()` reicht. Der 502 kommt gleich mit, weil er für alle drei Pfade derselbe ist und der Stream in Schritt 5 ihn schon braucht.

**KI-Auftrag im Wortlaut:**

> Lies `CLAUDE.md`, die Globalen Vorgaben in `docs/plan-chat-oberflaeche.md` und in `docs/spec-chat-oberflaeche.md` die Abschnitte 3.1, 3.2, 3.4 und 3.7. Lies die vorhandenen Controller im web-gateway, vor allem `KeycloakProxyController`.
>
> Prüfe zuerst, welche der Weiterleitungen `POST /api/messages` und `GET /api/history` es schon gibt, und sag mir das, bevor du etwas änderst.
>
> 1. Die Adresse des chat-service kommt aus einer Einstellung, zum Beispiel `CHAT_SERVICE_URL` mit Vorgabe `http://chat-service:8080`. Gibt es so eine Einstellung schon, verwende sie. Der Test braucht sie, um die Adresse auf einen eigenen Server umzubiegen.
> 2. Die Weiterleitungen stehen in einem eigenen Controller `ChatProxyController`, getrennt vom `KeycloakProxyController`. Schritt 5 ergänzt dort den Stream.
> 3. `POST /api/messages` leitet an `/messages` weiter, `GET /api/history?roomId=…&limit=…` an `/history?roomId=…&limit=…`. Status, `Content-Type` und Körper der Antwort gehen unverändert an den Browser zurück, auch bei 400 und 503. Das Gateway darf bei einem Fehler-Status des chat-service keine eigene Ausnahme werfen. Verwende dafür `onStatus` oder `exchange`, damit 4xx und 5xx nicht als Fehler behandelt werden.
> 4. Bei `GET /api/history` nimmt das Gateway `roomId` als `UUID` an. Eine ungültige `roomId` beantwortet Spring dann selbst mit 400, ohne den chat-service zu fragen. Damit dieser 400 beim Browser ankommt, braucht es die Freigabe von `/error` aus Schritt 3.
> 5. Ein `@ExceptionHandler` für `ResourceAccessException` **im `ChatProxyController`** antwortet mit 502, `Content-Type: text/plain` und «Chat-Dienst nicht erreichbar.». Kein globaler `@RestControllerAdvice`: Der würde auch eine `ResourceAccessException` aus dem `KeycloakProxyController` fangen, und bei einem Keycloak-Fehler stünde dann «Chat-Dienst nicht erreichbar.». Erkläre im Kommentar, wann diese Ausnahme kommt: Verbindung abgelehnt oder Name nicht auflösbar, also wenn der chat-service gestoppt ist oder noch startet.
>
> Schreib im Testordner eine Hilfsklasse `FakeChatService`, im selben Stil wie der `HttpServer` in `KeycloakProxyControllerTest`. Sie startet einen kleinen Server auf einem freien Port. Pro Test kann man festlegen, mit welchem Status, Content-Type und Körper er auf welchen Pfad antwortet, und er merkt sich die empfangenen Anfragen. `stop()` beendet ihn. Die Hilfsklasse wird in Schritt 5 wiederverwendet.
>
> Schreib dazu `ChatServiceProxyIntegrationTest` mit `@SpringBootTest(webEnvironment = RANDOM_PORT)` und echten HTTP-Aufrufen. Die Adresse des chat-service zeigt auf den `FakeChatService`. Fälle:
> - `POST /api/messages`: Der Körper kommt unverändert beim Fake an. Antwortet der Fake mit 202 und JSON, kommt genau das beim Test an,
> - der Fake antwortet mit 400: Beim Test kommt 400 an,
> - der Fake antwortet mit 503 und «Nachricht nicht gesendet: der Broker ist nicht erreichbar.»: Beim Test kommen 503 und dieser Text an,
> - `GET /api/history?roomId=…&limit=50`: Der Fake bekommt `roomId` und `limit` mit, sein JSON kommt unverändert beim Test an,
> - der Fake ist gestoppt: `POST /api/messages` und `GET /api/history` antworten beide mit 502, `text/plain` und «Chat-Dienst nicht erreichbar.»,
> - `GET /api/history?roomId=abc` ohne Token: 400, nicht 401. Der Fake bekommt dabei keine Anfrage.

**Test:**

```powershell
.\mvnw -pl web-gateway test "-Dtest=ChatServiceProxyIntegrationTest"
.\mvnw -pl web-gateway test
```

Erwartet: 6 Tests grün, danach alle Tests des web-gateway grün.

Gegenprobe: Den `@ExceptionHandler` vorübergehend entfernen. Dann müssen beide 502-Fälle rot werden, weil 500 kommt. Danach zurückstellen.

**Geprüft und korrigiert:**

- `.\mvnw -pl web-gateway test "-Dtest=ChatServiceProxyIntegrationTest"`: 6 Tests, alle grün. Danach alle Tests des web-gateway: 20 Tests, alle grün.
- Gegenprobe ohne den `@ExceptionHandler`: rot, weil 500 statt 502 kam.
- Neu ist die Einstellung `CHAT_SERVICE_URL`. Sie muss in Schritt 11 in die `.env.example`. Zudem gibt es ein Zeitlimit von 2 Sekunden, aber nur für den Aufbau der Verbindung und nicht für das Lesen. Sonst würde es in Schritt 5 den Stream abbrechen.
- `defaultStatusHandler(HttpStatusCode::isError, …)` mit leerem Körper ist nötig. Ohne diese Zeile wirft RestClient bei 4xx und 5xx eine Ausnahme. Der `@ExceptionHandler` fängt jedoch nur `ResourceAccessException`, also käme 500 statt der Antwort des chat-service, und die Seite zeigte «Nachricht nicht gesendet: unbekannter Fehler.».
- `answers502WhenChatServiceIsStopped` startet die Attrappe im `finally` auf demselben Port neu. Dies liegt daran, dass der Spring-Kontext die Adresse beim Start festhält und für alle Tests der Klasse im Cache bleibt. Mit einem neuen Port bekämen alle späteren Tests 502. Das `finally` sorgt dafür, dass ein roter Test die anderen nicht mitreisst.
- Die Adresse für `/history` wird mit Platzhaltern gebaut und nicht mit `URI.create` wie im `KeycloakProxyController`. Das ist unbedenklich, weil nur eine `UUID` und ein `int` hineinkommen und nie rohe Zeichen aus dem Browser.

---

## Schritt 5 — web-gateway: Den Stream weiterreichen

**Ziel:** `GET /api/stream?roomId=…` reicht den Stream des chat-service Zeile für Zeile an den Browser weiter. Das Gateway gibt `Last-Event-ID` mit, hat kein Zeitlimit und antwortet mit 502, wenn der chat-service fehlt.

**Warum hier:** Das ist die riskanteste Stelle im Gateway und bekommt darum einen eigenen Schritt. Drei Fehler würde man sonst erst spät merken: Mit `retrieve().body(…)` kommt nie etwas an. Ohne `Last-Event-ID` merkt man nichts, weil die Seite mit dem Set und dem Verlauf alles verdeckt. Mit einem Zeitlimit bricht der Stream erst nach 30 Sekunden ab, also nicht in einem kurzen Test.

**KI-Auftrag im Wortlaut:**

> Lies `CLAUDE.md`, die Globalen Vorgaben in `docs/plan-chat-oberflaeche.md` und in `docs/spec-chat-oberflaeche.md` den Abschnitt 3.3 ganz. Lies in `docs/spec-live-zustellung.md` die Abschnitte 1.2 und 3.6.
>
> 1. Im `ChatProxyController` aus Schritt 4 ein Endpunkt `GET /api/stream` mit `@RequestParam UUID roomId`, `@RequestHeader(name = "Last-Event-ID", required = false) String lastEventId` und `HttpServletResponse response`. Er gibt nichts zurück (`void`), sondern schreibt selbst in die Antwort. So gilt der `@ExceptionHandler` aus Schritt 4 auch für den Stream.
> 2. Er ruft den chat-service mit RestClient und **`exchange(…)`** auf, nicht mit `retrieve().body(…)`. Ist `lastEventId` nicht `null`, setzt er die Kopfzeile `Last-Event-ID` auf denselben Wert. Innerhalb von `exchange(…)`, in dieser Reihenfolge:
>    1. Ist der Status nicht 200: diesen Status, den Content-Type und den Körper unverändert weitergeben und aufhören.
>    2. Sonst `Content-Type: text/event-stream` und `Cache-Control: no-cache` setzen.
>    3. Den `InputStream` mit einem `BufferedReader` (UTF-8) Zeile für Zeile lesen. Jede Zeile mit `\n` in die Antwort schreiben und danach `flush()` aufrufen.
>
>    Erkläre im Kommentar, warum alles innerhalb von `exchange(…)` passieren muss: RestClient schliesst die Verbindung, sobald `exchange(…)` zurückkehrt. Und warum nicht `retrieve().body(…)`: Es liest die ganze Antwort, und ein SSE-Stream endet nie.
> 3. **Abbruch, während der Stream offen ist:** Das Lesen und Schreiben aus Punkt 2.3 steht in einem `try`/`catch` für `IOException`, innerhalb von `exchange(…)`. Zwei Fälle landen dort, und in beiden beendet der Endpunkt die Antwort normal, ohne Ausnahme nach aussen:
>    - **Der chat-service bricht ab**, zum Beispiel weil er gestoppt wird. Genau das passiert bei S5. Die Antwort an den Browser läuft dann schon. Würde die Ausnahme bis zum `@ExceptionHandler` fliegen, versuchte er einen 502 in einen laufenden Stream zu schreiben. Mit einem normalen Ende verbindet sich EventSource von selbst neu (Spec 5.6, Fall 1).
>    - **Der Browser trennt.** Dann hört der Endpunkt auf zu lesen, damit auch die Verbindung zum chat-service geschlossen wird.
>
>    In beiden Fällen nur eine Zeile mit `log.debug`, keine Fehlermeldung.
> 4. Kein Read-Timeout für diese Verbindung. Keine Kompression auf `text/event-stream`.
> 5. **Zeitlimit von Spring MVC:** Die Einstellung `spring.mvc.async.request-timeout` gilt nur für asynchrone Requests. Dieser Endpunkt schreibt jedoch selbst und läuft damit synchron. Prüfe deshalb mit dem 35-Sekunden-Test unten, ob die Einstellung hier überhaupt etwas bewirkt: Setze sie vorübergehend auf `5000`. Bleibt der Test grün, ist sie wirkungslos. Dann lass sie ganz weg und sag mir das, damit ich den Satz in der Spec 3.3 anpasse. Wird der Test rot, setze sie auf `-1`, mit Kommentar, dass sonst das Zeitlimit von etwa 30 Sekunden aus Bewertung 2 auch im Gateway gilt.
> 6. Erreicht das Gateway den chat-service nicht, wirft `exchange(…)` eine `ResourceAccessException`, bevor etwas geschrieben wurde. Der `@ExceptionHandler` aus Schritt 4 antwortet dann mit 502 und `text/plain`.
>
> Lege im Testordner des web-gateway eine eigene `SseTestClient` an, nach dem Vorbild der Klasse im chat-service. Es ist eine eigene Kopie, weil es kein gemeinsames Modul gibt (`PLANUNG.md`, Abschnitt 5).
>
> Erweitere `FakeChatService` so, dass er auf `/stream` eine Antwort mit `text/event-stream` offen halten und Zeilen zu einem selbst gewählten Zeitpunkt schreiben kann.
>
> Schreib dazu `StreamProxyIntegrationTest`. Fälle:
> - **Durchreichen ohne Puffer:** Der Fake schreibt ein Ereignis (`id:…` und `data:…`) und hält den Stream danach offen. Der Client bekommt dieses Ereignis innerhalb von 2 Sekunden, obwohl der Stream noch offen ist. `id` und `data` sind Zeichen für Zeichen gleich wie beim Fake,
> - der Content-Type beim Client beginnt mit `text/event-stream`,
> - **`Last-Event-ID`:** Der Client verbindet mit `Last-Event-ID: abc`. Der Fake hat genau `abc` bekommen. Ohne die Kopfzeile hat der Fake keine bekommen,
> - der Fake antwortet auf `/stream` mit 400: Beim Client kommt 400 an,
> - der Fake ist gestoppt: Der Client bekommt 502, `text/plain` und nicht `text/event-stream`,
> - **Abbruch während des Streams:** Der Fake schickt ein Ereignis und schliesst danach die Verbindung. Der Client bekommt das Ereignis und danach ein normales Ende des Streams. Im Stream steht kein 502 und kein «Chat-Dienst nicht erreichbar.»,
> - **kein Zeitlimit:** Der Fake schreibt ein Ereignis, wartet 35 Sekunden und schreibt ein zweites. Der Client bekommt beide. Der Test dauert bewusst so lange, weil das Zeitlimit von Spring bei etwa 30 Sekunden liegt. Zudem schützt er gegen ein Read-Timeout am RestClient. Schreib beides in den Kommentar des Tests.

**Test:**

```powershell
.\mvnw -pl web-gateway test "-Dtest=StreamProxyIntegrationTest"
.\mvnw -pl web-gateway test
```

Erwartet: 7 Tests grün, danach alle Tests des web-gateway grün.

Gegenprobe 1: Das Weitergeben von `Last-Event-ID` vorübergehend auskommentieren. Dann muss der `Last-Event-ID`-Test rot werden.

Gegenprobe 2: Das Lesen innerhalb von `exchange(…)` vorübergehend durch `retrieve().body(String.class)` ersetzen. Dann muss «Durchreichen ohne Puffer» rot werden, weil nichts ankommt, solange der Stream offen ist.

Gegenprobe 3: `spring.mvc.async.request-timeout` vorübergehend auf `5000` setzen. Bleibt der 35-Sekunden-Test grün, ist die Einstellung bei diesem synchronen Endpunkt wirkungslos und wird weggelassen (Punkt 5 im Auftrag). Den 35-Sekunden-Test behalte ich so oder so.

Danach alles zurückstellen.

**Geprüft und korrigiert:**

- `.\mvnw -pl web-gateway test "-Dtest=StreamProxyIntegrationTest"`: 7 Tests, alle grün, in rund 38 Sekunden wegen des 35-Sekunden-Tests. Danach alle Tests des web-gateway: 27 Tests, alle grün.
- Gegenprobe 1 ohne das Weitergeben von `Last-Event-ID`: rot, die Attrappe bekam `null` statt `"abc"`.
- Gegenprobe 2 mit `retrieve().body(String.class)` statt `exchange(…)`: rot, solange der Stream offen war, kam nichts an.
- Gegenprobe 3 mit `request-timeout: 5000`: Der 35-Sekunden-Test blieb grün. Die Einstellung ist also wirkungslos und wird weggelassen, siehe «Änderungen nach dem Push». Dies liegt daran, dass der Endpunkt `void` ist und synchron im Thread der Anfrage schreibt. Es läuft keine Uhr wie beim `SseEmitter`. Der Preis dafür ist ein Thread von Tomcat pro offenem Stream.
- Zusätzliche Gegenprobe ohne das `catch` beim Lesen: rot, im laufenden Stream stand «Chat-Dienst nicht erreichbar.». Dies liegt daran, dass RestClient jede `IOException` im `exchange`-Block als `ResourceAccessException` verpackt, also greift der 502-Handler. Die Antwort ist zu diesem Zeitpunkt jedoch schon committed: Status 200 und Kopfzeilen sind verschickt, und nur der Text des 502 landet noch im Körper.
- Zusätzliche Gegenprobe ohne `flushBuffer()`: rot, Status 0 statt 200. Ohne diese Zeile kommen Status und Kopfzeilen erst mit dem ersten Ereignis beim Browser an. In einem stillen Raum gäbe es dann kein `onopen`, und die Seite würde den Verlauf nicht laden.
- Alle Gegenproben sind zurückgestellt.

---

## Schritt 6 — web-ui: Projekt umstellen und Doppelte erkennen

**Ziel:** Das vorhandene Projekt in `web-ui/` ist auf JavaScript ohne Keycloak umgestellt, die Tests laufen im Container, und eine Funktion `mergeMessages` fügt neue Nachrichten ohne Doppelte in die Liste ein.

**Warum hier:** Das Erkennen der Doppelten ist der Kern von Spec 5.7 und einer der zwei Pflichttests aus Teil D. Es lässt sich ohne Browser, ohne Server und ohne React prüfen. Alle späteren Schritte der web-ui bauen darauf auf. Das Umstellen des Projekts gehört in denselben Schritt, weil ohne es kein Test der web-ui laufen kann.

**KI-Auftrag im Wortlaut:**

> Lies `CLAUDE.md`, die Globalen Vorgaben in `docs/plan-chat-oberflaeche.md` und in `docs/spec-chat-oberflaeche.md` die Abschnitte 1.2, 3.5, 5.3, 5.4 und 5.7. Lies alle Dateien in `web-ui/` ausser `node_modules/`.
>
> In `web-ui/` gibt es schon ein Projekt mit TypeScript und Keycloak. Es wird ersetzt, weil es in dieser Ausbaustufe keine Anmeldung gibt (Spec 1.2) und die Seite in JavaScript geschrieben wird (Globale Vorgaben). Der alte Stand bleibt in der Git-Geschichte.
>
> 1. **Löschen:** `src/App.tsx`, `src/main.tsx`, den Ordner `src/auth/` (`keycloak.ts`, `pkce.ts`, `pkce.test.ts`), `tsconfig.json` und `vite.config.ts`. Gibt es weitere `tsconfig.*.json` oder `.ts`-Dateien, zeig sie mir zuerst, bevor du sie löschst.
> 2. **`package.json`:** `typescript` und alle `@types/*` entfernen, ebenso Abhängigkeiten, die nur `src/auth/` gebraucht hat. Das Skript `build` wird zu `vite build`. Heute steht dort `tsc --noEmit && vite build`, und ohne `tsconfig.json` würde damit der Docker-Build in Schritt 11 scheitern. Ein Skript `test` mit `vitest run`. Diese Abhängigkeiten müssen drin sein: `react`, `react-dom`, als Entwicklungsabhängigkeiten `vite`, `@vitejs/plugin-react`, `vitest`, `jsdom`, `@testing-library/react`, `@testing-library/jest-dom`.
> 3. **Neu anlegen:** `vite.config.js` mit dem React-Plugin und dem Testbereich (`environment: "jsdom"`, eine Setup-Datei `src/setupTests.js`), `src/main.jsx` und eine leere `src/App.jsx`. In `index.html` den Verweis von `/src/main.tsx` auf `/src/main.jsx` ändern.
> 4. **`src/setupTests.js`:** lädt `@testing-library/jest-dom` und setzt `process.env.TZ = "Europe/Zurich"`. Erkläre im Kommentar, warum: Der Test-Container läuft sonst in UTC, und der Test für die Uhrzeit würde «09:15» statt «10:15» sehen. So braucht kein Testbefehl ein `-e TZ`.
> 5. **`.gitignore`:** Prüfe, dass `node_modules/` und `dist/` schon drinstehen. Ändere nur etwas, wenn eines fehlt.
> 6. `src/rooms.js` mit den zwei festen Räumen aus Spec 3.5 als Konstante `ROOMS`, je mit `id` und `name`.
> 7. `src/mergeMessages.js` mit genau einer Funktion `mergeMessages(shownMessages, seenIds, incomingMessages, currentRoomId)`. Sie verändert nichts, was hereinkommt, und gibt `{ messages, seenIds }` zurück:
>    - Nachrichten mit einer anderen `roomId` als `currentRoomId` werden verworfen (Spec 5.4),
>    - Nachrichten, deren `id` schon in `seenIds` steht, werden nicht eingefügt,
>    - alle anderen werden eingefügt, und ihre `id` kommt in ein **neues** `Set`,
>    - die Liste ist danach nach `sentAt` sortiert, die älteste oben (Spec 5.3).
>
>    Erkläre im Kommentar, warum die Funktion nichts verändert: React merkt eine Änderung nur, wenn eine neue Liste und ein neues Set kommen.
>
> Schreib dazu `src/mergeMessages.test.js`:
> - **Pflichttest «nach einer Neuverbindung keine Doppelten»:** Zuerst kommen 2 Nachrichten aus dem Stream, dann der Verlauf mit 5 Nachrichten, darunter die 2 aus dem Stream. Danach wird eine Neuverbindung nachgestellt: Der Verlauf kommt noch einmal, mit denselben 5 und einer neuen. Erwartet: 6 Nachrichten, jede `id` genau einmal, die neue ist dabei,
> - eine Nachricht aus einem anderen Raum wird verworfen,
> - eine Live-Nachricht, die vor dem Verlauf ankommt, steht danach an der richtigen Stelle nach `sentAt`,
> - die übergebene Liste und das übergebene Set sind nach dem Aufruf unverändert.
>
> Die vorhandene `package-lock.json` passt nach Punkt 2 nicht mehr zur `package.json`. Erzeuge sie mit dem ersten Befehl unten neu, mit `npm install` statt `npm ci`. Die neue Datei kommt ins Repository.

**Test:**

Zuerst die `package-lock.json` neu erzeugen:

```powershell
docker run --rm -v "${PWD}/web-ui:/app" -w /app node:22 npm install
```

Danach:

```powershell
docker run --rm -v "${PWD}/web-ui:/app" -w /app node:22 sh -c "npm ci && npx vitest run && npm run build"
```

Erwartet: 4 Tests, alle grün. `pkce.test.ts` läuft nicht mehr mit, weil es gelöscht ist. `npm run build` gelingt ohne `tsc` und ohne `tsconfig.json`.

Gegenprobe: In `mergeMessages` die Prüfung gegen `seenIds` vorübergehend entfernen. Dann muss der Pflichttest rot werden, weil Nachrichten doppelt erscheinen. Danach zurückstellen.

**Geprüft und korrigiert:**

- Die Dateien mit TypeScript und Keycloak sind gelöscht, `typescript` und `@types/*` aus der `package.json` entfernt. Das Skript `build` ist jetzt nur noch `vite build`. Die vorhandenen Hauptversionen sind geblieben: Vite 7, Vitest 3, React 19.
- `npm ci && npx vitest run && npm run build` im Container `node:22`: 4 Tests, alle grün. `pkce.test.ts` läuft nicht mehr mit, weil es gelöscht ist. `npm run build` gelingt ohne `tsc`.
- Gegenprobe ohne die Prüfung gegen `seenIds`: Der Pflichttest wird rot, mit 13 statt 6 Nachrichten. m1 bis m3 stehen doppelt, m4 und m5 dreifach. Damit sind beide Grenzen belegt: Stream und Verlauf (m4 und m5 kamen zuerst aus dem Stream) und die Neuverbindung (der zweite Verlauf hat alles noch einmal gebracht). Die KI hatte die Ausgabe zuerst abgeschnitten, nur einen Teil der Doppelten gesehen und die Frage dazu falsch gestellt. Die Zeile ist wieder zurückgestellt.
- `mergeMessages` gibt eine Kopie von Set und Liste zurück, statt das Übergebene zu verändern. Dies liegt daran, dass React den State mit `Object.is` vergleicht. Zudem ruft React im StrictMode, den `main.jsx` verwendet, jede Update-Funktion in der Entwicklung zweimal auf. Mit einem veränderten Set würde eine neue Nachricht beim zweiten Aufruf als doppelt gelten und verschwinden.
- Sortiert wird mit `Date.parse`, und das kennt nur Millisekunden. Zwei Nachrichten in derselben Millisekunde gelten als gleich alt. Die stabile Sortierung behält dann die Reihenfolge aus dem Verlauf bei, die der chat-service auf die Mikrosekunde genau sortiert hat. Angezeigt wird ohnehin nur `HH:MM`.
- `npm audit` meldet 6 Schwachstellen, alle nur in den Werkzeugen für Tests und Build. Für die ausgelieferte Seite meldet `npm audit --omit=dev` 0. Ein Update auf Vitest 5 wäre eine neue Hauptversion, darum bleibt es so.

---

## Schritt 7 — web-ui: Eine Nachricht anzeigen

**Ziel:** Eine Komponente zeigt eine Nachricht mit Absender und Uhrzeit, eigene rechts mit «Du», fremde links mit Namen. Fremder Text ist immer Text, lange Wörter brechen um.

**Warum hier:** Das ist der zweite Pflichttest aus Teil D. Er lässt sich mit einer einzelnen Komponente prüfen, ohne Stream und ohne Server.

**KI-Auftrag im Wortlaut:**

> Lies `CLAUDE.md`, die Globalen Vorgaben in `docs/plan-chat-oberflaeche.md` und in `docs/spec-chat-oberflaeche.md` die Abschnitte 4.2, 5.5 und 5.9.
>
> 1. `src/formatTime.js` mit einer Funktion `formatTime(sentAt)`, die genau das aus Spec 5.5 macht: `new Date(sentAt)` und danach in einer eigenen Zeile `toLocaleTimeString("de-CH", { hour: "2-digit", minute: "2-digit" })`.
> 2. `src/MessageItem.jsx` mit den Props `message` und `ownSenderId`:
>    - eigen, wenn `message.senderId === ownSenderId`: rechtsbündig, hellblau, darüber «Du · 10:16»,
>    - sonst: linksbündig, grau, darüber `senderName · 10:15`,
>    - der Inhalt steht als `{message.content}` im JSX.
> 3. `src/MessageList.jsx` zeigt eine Liste von `MessageItem`, mit `message.id` als `key`.
> 4. `src/chat.css` mit `overflow-wrap: anywhere` auf dem Nachrichtenbereich und den Farben für eigen und fremd.
>
> Schreib dazu `src/MessageItem.test.jsx`:
> - **Pflichttest «fremder Text erscheint als Text»:** Eine fremde Nachricht mit `content: "<img src=x onerror=alert(1)>"` wird gerendert. `getByText` findet genau diesen Text, und `container.querySelector("img")` ist `null`,
> - eine eigene Nachricht zeigt «Du» und nicht den Namen,
> - eine fremde Nachricht zeigt den `senderName`,
> - `sentAt` `2026-12-18T09:15:30.123456Z` wird als «10:15» angezeigt.

**Test:**

```powershell
docker run --rm -v "${PWD}/web-ui:/app" -w /app node:22 sh -c "npm ci && npx vitest run src/MessageItem.test.jsx"
```

Erwartet: 4 Tests, alle grün. Der Befehl hat bewusst kein `-e TZ`. So prüft der Uhrzeit-Test gleich mit, dass die Setup-Datei aus Schritt 6 die Zeitzone setzt.

Gegenprobe: In `MessageItem` den Inhalt vorübergehend mit `dangerouslySetInnerHTML={{ __html: message.content }}` rendern. Dann muss der Pflichttest rot werden, weil ein `<img>` entsteht. Danach zurückstellen.

**Geprüft und korrigiert:**

- `npx vitest run src/MessageItem.test.jsx` im Container ohne `-e TZ`: 4 Tests, alle grün. Danach alle Tests der web-ui: 8 Tests, alle grün.
- Gegenprobe mit `dangerouslySetInnerHTML`: rot. Beim ersten Versuch scheiterte jedoch schon `getByText`, weil aus dem Text ein echtes `<img>`-Element geworden war und kein Text mehr im DOM stand. Die Prüfung auf `<img>` lief deshalb gar nicht. Ich habe die Reihenfolge im Test umgestellt. Jetzt scheitert er genau an `expected <img src="x" onerror="alert(1)"></img> to be null`.
- Zusätzliche Gegenprobe ohne `process.env.TZ` in der Setup-Datei: Die 3 Tests mit Uhrzeit werden rot. Die Setup-Datei setzt die Zeitzone also wirklich.
- Beide Gegenproben sind zurückgestellt.
- In der Setup-Datei steht zudem `cleanup()`. Dies liegt daran, dass Vitest ohne `globals` läuft und React Testing Library dann nicht von selbst nach jedem Test aufräumt. Sonst lägen die gerenderten Nachrichten eines Tests noch im DOM des nächsten.
- jsdom lädt keine Bilder und löst `onerror` deshalb nie aus. Ein Test auf einen Aufruf von `alert` wäre immer grün, auch mit der Lücke. Darum prüft der Test das `<img>`-Element.
- `MessageList` nimmt `message.id` als `key` und nicht den Index. Mit dem Index würde React beim Einfügen älterer Nachrichten davor die falschen Elemente wiederverwenden.
- `overflow-wrap: anywhere` steht nur auf `.message-list`, weil die Eigenschaft vererbt wird. Sie bricht nur Wörter um, die allein nicht in eine Zeile passen. `word-break: break-all` würde dagegen jedes Wort am Zeilenende zerhacken.

---

## Schritt 8 — web-ui: Senden und Fehler anzeigen

**Ziel:** Ein Eingabefeld mit «Senden»-Knopf schickt die Nachricht ab. Bei jedem Fehler erscheint der passende Text in Rot, und der Text bleibt im Feld.

**Warum hier:** Das Senden hängt nicht vom Stream ab und lässt sich mit einem nachgestellten `fetch` vollständig prüfen. Zudem steckt hier S7 drin, und die Tabelle aus Spec 5.8 hat sechs Fälle, die alle einen Test brauchen.

**KI-Auftrag im Wortlaut:**

> Lies `CLAUDE.md`, die Globalen Vorgaben in `docs/plan-chat-oberflaeche.md` und in `docs/spec-chat-oberflaeche.md` die Abschnitte 3.2, 5.8 und 5.9 (leere Nachricht).
>
> 1. `src/sendErrorText.js` mit einer Funktion `sendErrorText(status)`, die für 400, 502, 503 und jeden anderen Fehler-Status genau den Text aus der Tabelle in Spec 5.8 zurückgibt.
> 2. `src/Composer.jsx` mit den Props `roomId`, `senderId` und `senderName`:
>    - Der Knopf ist `disabled`, solange `text.trim() === ""` ist und solange ein Request läuft.
>    - Beim Senden `fetch("/api/messages", …)` mit `POST`, `Content-Type: application/json` und dem Körper aus Spec 3.2.
>    - Bei 202: Feld leeren, Fehlermeldung entfernen.
>    - Bei jedem anderen Status: `sendErrorText(status)` in Rot über dem Feld anzeigen, Text im Feld lassen. Den Körper der Antwort nicht auslesen.
>    - Wirft `fetch` eine Ausnahme: «Verbindung zum Server nicht möglich.» in Rot, Text im Feld lassen.
>
> Schreib dazu `src/Composer.test.jsx`. `fetch` wird mit `vi.stubGlobal` ersetzt. Fälle:
> - 202: Das Feld ist danach leer, keine Fehlermeldung, und `fetch` bekam genau die vier Felder aus Spec 3.2,
> - 400, 502, 503 und 500: Je der richtige Text in Rot, der Text bleibt im Feld, der Knopf ist danach wieder verfügbar,
> - `fetch` wirft: «Verbindung zum Server nicht möglich.», der Text bleibt im Feld,
> - Feld leer oder nur Leerzeichen: Der Knopf ist `disabled`, und ein Klick ruft `fetch` nicht auf,
> - solange `fetch` noch nicht geantwortet hat, ist der Knopf `disabled`.

**Test:**

```powershell
docker run --rm -v "${PWD}/web-ui:/app" -w /app node:22 sh -c "npm ci && npx vitest run src/Composer.test.jsx"
```

Erwartet: alle Tests grün.

Gegenprobe: `text.trim() === ""` vorübergehend durch `text === ""` ersetzen. Dann muss der Test mit den Leerzeichen rot werden. Danach zurückstellen.

**Geprüft und korrigiert:**

- `npx vitest run src/Composer.test.jsx`: 9 Tests, alle grün, ohne Warnungen. Danach alle Tests der web-ui: 17 Tests, alle grün.
- Gegenprobe mit `text === ""` statt `text.trim() === ""`: rot, beim Test mit den Leerzeichen an `toBeDisabled()`.
- Nachfrage beim Grillen: Die zweite Prüfung von `isDisabled` in `handleSubmit` war durch keinen Test belegt. Der Test klickte nur auf den gesperrten Knopf, und dieser Klick kommt in jsdom gar nicht beim Formular an. Neu ist der Fall «auch ein Abschicken ohne Knopf sendet bei Leerzeichen nichts» mit `fireEvent.submit(form)`. Gegenprobe ohne die Prüfung in `handleSubmit`: rot.
- Nachfrage beim Grillen: Der Test zum Netzwerkfehler prüfte nicht, ob der Knopf danach wieder verfügbar ist. Neu steht dort `expect(button).toBeEnabled()`. Gegenprobe mit `setSending(false)` am Ende von `try` statt im `finally`: rot an `toBeEnabled()`. Ohne die neue Zeile wäre der Test grün geblieben.
- Alle Gegenproben sind zurückgestellt.
- `event.preventDefault()` ist nötig. Ohne diese Zeile würde der Browser das Formular normal abschicken und die Seite neu laden. Dann wäre der ganze State weg: Name, `senderId`, Raum und der eingetippte Text. jsdom lädt keine Seiten, darum merkt das kein Unit-Test. Sehen würde man es erst im Browser bei S2 oder S3.
- Korrektur an einer Frage der KI: Bei S7 ist der chat-service weg, nicht das Gateway. Das Gateway antwortet dann mit 502, und `fetch` wirft keine Ausnahme. Das `finally` braucht es für den Netzwerkfehler, wenn das Gateway selbst weg ist. Ohne `finally` bliebe der Knopf dann für immer gesperrt.
- Dass die Fehlermeldung rot ist, prüft der Test nur über die Klasse `send-error`, weil Vitest die CSS-Dateien nicht lädt. Ob sie im Browser wirklich rot erscheint, zeigt S7 in Schritt 12.

---

## Schritt 9 — web-ui: Stream und Verlauf, mit Neuverbindung

**Ziel:** Ein Hook öffnet den Stream eines Raums, lädt nach jedem `onopen` den Verlauf und öffnet nach einem endgültigen Abbruch nach 2 Sekunden selbst ein neues EventSource.

**Warum hier:** Das baut auf `mergeMessages` (Schritt 6) auf. Zudem ist das die riskanteste Stelle der Seite: Gibt EventSource nach einem 502 auf und die Seite öffnet kein neues, ist sie bei S5 tot, und im Normalfall würde es niemand merken.

**KI-Auftrag im Wortlaut:**

> Lies `CLAUDE.md`, die Globalen Vorgaben in `docs/plan-chat-oberflaeche.md` und in `docs/spec-chat-oberflaeche.md` die Abschnitte 5.3, 5.4 und 5.6 ganz.
>
> `src/useRoomStream.js` mit einem Hook `useRoomStream(roomId)`. Er gibt `{ messages, status, historyUnavailable }` zurück. Liste und `seenIds` hält er im State und aktualisiert sie nur über `mergeMessages`.
>
> 1. **Betreten (Spec 5.3):** Liste und `seenIds` leeren, dann `new EventSource("/api/stream?roomId=" + roomId)`.
> 2. **`onopen`:** `status` auf «verbunden», dann `fetch("/api/history?roomId=…&limit=50")`. Bei 200 die Antwort über `mergeMessages` einfügen und `historyUnavailable` auf `false`. Bei 503 `historyUnavailable` auf `true` und die Liste behalten. Der Verlauf wird nach **jedem** `onopen` geladen, nicht nur beim ersten.
> 3. **`onmessage`:** `JSON.parse(event.data)` und über `mergeMessages` einfügen.
> 4. **`onerror`:** `status` auf «Verbindung unterbrochen, verbinde neu…». Ist `readyState` gleich `EventSource.CLOSED`, nach 2000 ms selbst ein neues EventSource öffnen, mit denselben Handlern. Ist er `CONNECTING`, nichts weiter tun, der Browser verbindet selbst neu. Erkläre beide Fälle im Kommentar.
> 5. **Verlassen oder Raumwechsel (Spec 5.4):** Im Aufräumen des `useEffect` das **aktuelle** EventSource mit `close()` schliessen und einen laufenden Timer mit `clearTimeout` löschen. Nach einer Neuverbindung bei `CLOSED` gibt es ein zweites EventSource. Deshalb hält der Hook das jeweils aktuelle in einem `useRef` und ersetzt es bei jeder Neuverbindung. Würde das Aufräumen nur das erste schliessen, bliebe nach dem Raumwechsel ein Stream offen, und S4 verlangt genau einen. Erkläre das im Kommentar.
> 6. **Alte Antworten verwerfen:** Eine Verlaufsantwort, die ankommt, nachdem der Raum gewechselt hat, wird nicht eingefügt. `mergeMessages` verwirft schon Nachrichten mit fremder `roomId`. Zusätzlich prüft der Hook vor dem Einfügen, ob der Effekt noch aktiv ist.
>
> Schreib dazu `src/useRoomStream.test.jsx`. EventSource wird mit `vi.stubGlobal` durch eine Klasse `FakeEventSource` im Test ersetzt. Sie merkt sich alle erzeugten Instanzen und hat Methoden, um `onopen`, `onmessage` und `onerror` auszulösen und `readyState` zu setzen. `fetch` wird ebenfalls ersetzt. Für die 2 Sekunden `vi.useFakeTimers()`. Fälle:
> - der Verlauf wird erst nach `onopen` geladen, nicht vorher,
> - nach einem zweiten `onopen` wird der Verlauf noch einmal geladen, und es gibt keine Doppelten,
> - `onerror` mit `CLOSED`: Nach 1999 ms gibt es noch kein neues EventSource, nach 2000 ms genau eines,
> - `onerror` mit `CONNECTING`: Auch nach 5000 ms gibt es kein neues EventSource,
> - die Statusanzeige wechselt bei `onerror` auf «Verbindung unterbrochen, verbinde neu…» und bei `onopen` auf «verbunden»,
> - Verlauf antwortet mit 503: `historyUnavailable` ist `true`, die Live-Nachrichten bleiben,
> - Raumwechsel von B nach A: Das EventSource von B ist geschlossen, ein später ankommender Verlauf von B erscheint nicht in A,
> - Raumwechsel nach einer Neuverbindung: `onerror` mit `CLOSED`, nach 2000 ms gibt es ein zweites EventSource, dann Raumwechsel. Erwartet: Auch das zweite ist geschlossen, und offen ist nur das EventSource des neuen Raums.

**Test:**

```powershell
docker run --rm -v "${PWD}/web-ui:/app" -w /app node:22 sh -c "npm ci && npx vitest run src/useRoomStream.test.jsx"
```

Erwartet: alle Tests grün.

Gegenprobe 1: Den Zweig für `EventSource.CLOSED` in `onerror` vorübergehend entfernen. Dann muss der Test «`onerror` mit `CLOSED`» rot werden.

Gegenprobe 2: Im Aufräumen vorübergehend das erste EventSource schliessen statt des aktuellen aus dem `useRef`. Dann muss der Test «Raumwechsel nach einer Neuverbindung» rot werden.

Danach beides zurückstellen.

**Geprüft und korrigiert:**

- `npx vitest run src/useRoomStream.test.jsx`: 9 Tests, alle grün, ohne act-Warnungen. Danach alle Tests der web-ui: 26 Tests, alle grün.
- Beim ersten Lauf war ein Test rot, und der Fehler lag im Test der KI. Die Hilfsfunktion `openSources` zählte nur, ob `close()` aufgerufen wurde. Das erste EventSource von Raum B hatte der Browser aber selbst mit `CLOSED` aufgegeben und galt deshalb fälschlich als offen. Jetzt zählt der `readyState`.
- Gegenprobe 1 ohne den Zweig für `EventSource.CLOSED`: rot, zwei Tests, weil es bei einem statt zwei EventSource blieb.
- Gegenprobe 2, das Aufräumen schliesst das erste statt des aktuellen EventSource: rot, das zweite blieb offen.
- Nachfrage beim Grillen: Ein verspäteter 503 aus dem alten Raum könnte im neuen Raum den Hinweis setzen. Neu ist der Fall «ein verspäteter 503 aus dem alten Raum setzt im neuen keinen Hinweis». Gegenprobe ohne die Prüfung auf `active` nach `await fetch`: rot, `historyUnavailable` war in Raum A `true`.
- Alle Gegenproben sind zurückgestellt.
- Bei einem Ausfall des chat-service von etwa 7 Sekunden versucht es zuerst der Browser selbst einmal. Dieser Versuch bekommt 502, und EventSource wird `CLOSED`. Danach öffnet die Seite alle 2 Sekunden ein neues, immer nur eines gleichzeitig, bis eines 200 bekommt. Die Pause wächst nicht. Die etwa 3 Sekunden bis zum ersten Versuch des Browsers stehen nicht im Code. Der Server könnte sie mit einer `retry:`-Zeile ändern, und der chat-service schickt keine. Die geschätzten 3 bis 4 EventSource habe ich nicht gemessen. Das zeigt S5 in Schritt 12 im Netzwerk-Tab.
- `setView` bekommt eine Funktion und keinen Wert. Dies liegt daran, dass die Handler im Effekt entstehen, der nur beim Raumwechsel läuft. Mit einem Wert sähen sie immer die leere Liste vom Betreten des Raums. Zudem würden sich zwei Updates kurz nacheinander überschreiben.
- `active` schützt vor allem `setHistoryUnavailable`, das keine `roomId` hat und darum von `mergeMessages` nicht gefiltert wird. Die Prüfung steht nach jedem `await`, weil an jeder dieser Stellen der Raum inzwischen gewechselt haben kann.
- Committet und gepusht: `91f5288` auf `main`.

---

## Schritt 10 — web-ui: Die zwei Bildschirme zusammensetzen

**Ziel:** Die Seite hat den Startbildschirm mit Name und Räumen und den Chat-Bildschirm mit Kopfzeile, Liste und Eingabefeld. Die `senderId` wird einmal pro Fenster erzeugt.

**Warum hier:** Alle Teile sind einzeln geprüft. Jetzt werden sie zusammengesteckt. Was hier noch schiefgehen kann, ist vor allem der Ablauf zwischen den Bildschirmen: Name vergessen, neue `senderId` beim Raumwechsel, Neuladen statt Wechsel.

**KI-Auftrag im Wortlaut:**

> Lies `CLAUDE.md`, die Globalen Vorgaben in `docs/plan-chat-oberflaeche.md` und in `docs/spec-chat-oberflaeche.md` die Abschnitte 4.1, 4.2, 5.2 und 5.4.
>
> 1. `src/StartScreen.jsx`: Namensfeld und je ein Knopf pro Raum aus `ROOMS`. Die Raum-Knöpfe sind `disabled`, solange `name.trim() === ""` ist.
> 2. `src/ChatScreen.jsx`: Kopfzeile mit «◄ Räume», Raumname, eigenem Namen und Statusanzeige (grau oder grün, Spec 5.6). Darunter in Grau «Verlauf zurzeit nicht verfügbar.», wenn `historyUnavailable` stimmt. Dann `MessageList`, Fehlermeldung und `Composer`. Daten aus `useRoomStream(roomId)`.
> 3. `src/App.jsx` hält `name`, `currentRoomId` und `senderId` im State. Die `senderId` entsteht einmal beim ersten Rendern mit `"web-" + crypto.randomUUID()` (Spec 5.2). Erkläre im Kommentar, dass `crypto.randomUUID` nur in «sicheren Kontexten» verfügbar ist und `http://localhost` dazu zählt. «◄ Räume» setzt nur `currentRoomId` zurück, der Name bleibt.
>
> Schreib dazu `src/App.test.jsx`. EventSource, `fetch` und `crypto.randomUUID` werden ersetzt. Fälle:
> - bei leerem Namen sind beide Raum-Knöpfe `disabled`, nach Eingabe eines Namens nicht mehr,
> - nach Klick auf «Allgemein» erscheint der Chat-Bildschirm mit «Allgemein» und dem Namen in der Kopfzeile,
> - nach «◄ Räume» steht der Name noch im Feld,
> - nach einem Wechsel von «Entwicklung» zu «Allgemein» ist `crypto.randomUUID` genau einmal aufgerufen worden, und beim Senden wird dieselbe `senderId` verwendet.

**Test:**

```powershell
docker run --rm -v "${PWD}/web-ui:/app" -w /app node:22 sh -c "npm ci && npx vitest run"
```

Erwartet: Alle Tests der web-ui sind grün, auch die aus den Schritten 6 bis 9.

Gegenprobe: Die `senderId` vorübergehend in `ChatScreen` statt in `App` erzeugen. Dann muss der Test mit dem Raumwechsel rot werden, weil `crypto.randomUUID` zweimal aufgerufen wird. Danach zurückstellen.

**Geprüft und korrigiert:**

- `npx vitest run src/App.test.jsx`: 4 Tests, alle grün. Danach alle Tests der web-ui: 30 Tests, alle grün, und `npm run build` gelingt.
- Gegenprobe mit der `senderId` im `ChatScreen` statt in `App`: rot, `crypto.randomUUID` wurde 3-mal statt 1-mal aufgerufen. Einmal in `App`, weil die Zeile dort noch stand, und je einmal pro Betreten eines Raums.
- Nachgeprüft beim Grillen: Mit `useState(createSenderId())` statt `useState(createSenderId)` ist der Test ebenfalls rot, 5 statt 1 Aufruf. Dies liegt daran, dass JavaScript das Argument bei jedem Rendern von `App` auswertet, also bei jedem Tippen und bei jedem Wechsel. React behält zwar nur den ersten Wert, aber `randomUUID` läuft trotzdem jedes Mal. Mit der Funktion ruft React sie nur beim ersten Rendern auf.
- Beide Änderungen sind zurückgestellt.
- Zusatz der KI: Die Liste scrollt bei einer neuen Nachricht ans Ende, damit bei S3 die neuen Nachrichten sichtbar sind. In jsdom lässt sich das nicht testen, weil jsdom nichts layoutet. S3 im Browser zeigt es.
- «◄ Räume» setzt `currentRoomId` auf `null`, und `App.jsx` gibt in Zeile 38 mit einem frühen `return` den `StartScreen` zurück. Der `ChatScreen` verschwindet damit aus dem Baum. React ruft das Aufräumen von `useRoomStream` auf, und das schliesst den alten Stream, bevor der neue Raum seinen eigenen öffnet.
- `StartScreen` übergibt `onClick={() => onSelectRoom(room.id)}`. Mit `onClick={onSelectRoom(room.id)}` würde `onSelectRoom` schon beim Rendern für jeden Knopf aufgerufen, und die Seite spränge sofort in den letzten Raum, ohne Klick und mit leerem Namen.

---

## Schritt 11 — In den Stack

**Ziel:** `docker compose up -d --build` baut die web-ui im Dockerfile des Gateways, der chat-service bekommt die Verbindungsdaten der Datenbank, und die README sagt, wie man startet und testet.

**Warum zuletzt:** Ein Dockerfile für etwas zu schreiben, das noch nicht läuft, wäre Arbeit auf Verdacht. Jetzt sind alle Teile einzeln geprüft.

**KI-Auftrag im Wortlaut:**

> Lies `CLAUDE.md`, die Globalen Vorgaben in `docs/plan-chat-oberflaeche.md`, in `docs/spec-chat-oberflaeche.md` die Abschnitte 2, 3.7, 5.1 und 5.10. Lies `docker-compose.yml`, `.env.example`, `.gitignore`, `README.md` und das Dockerfile des web-gateway.
>
> Die Punkte 1 bis 3 sind schon vorhanden. **Prüfe sie nur und ändere nur, wenn etwas fehlt.** Baue vor allem keine zweite Node-Stufe. Sag mir zu jedem Punkt, ob du etwas geändert hast.
>
> 1. **Dockerfile des web-gateway:** Es hat schon eine Stufe `ui` mit `node:22-alpine` und ein `COPY --from=ui … static/`. Prüfe, dass die Stufe `npm ci` und `npm run build` aufruft und dass das Ergebnis vor dem Maven-Build nach `src/main/resources/static/` des Gateways kopiert wird. Nach Schritt 6 ruft `npm run build` nur noch `vite build` auf. Das soll ohne Änderung am Dockerfile funktionieren.
> 2. **Build-Kontext:** Er ist in `docker-compose.yml` schon das Wurzelverzeichnis (`.`). Nur prüfen.
> 3. **`.dockerignore`:** Sie schliesst `**/node_modules/` und `web-ui/dist/` schon aus. Nur prüfen.
> 4. **chat-service in `docker-compose.yml`:** `POSTGRES_HOST: postgres` und `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` aus der `.env`, so wie beim batch-writer. Bewusst **kein** `depends_on: postgres`. Schreib das als Kommentar in die Datei, mit Verweis auf Spec 3.4. Kein Port-Mapping.
> 5. **`.env.example`:** Prüfe, ob einer der Schritte 1 bis 10 eine neue Variable eingeführt hat (zum Beispiel `CHAT_SERVICE_URL`). Wenn ja, mit Beispielwert und deutschem Kommentar eintragen. Wenn nein, nichts ändern und mir das so sagen.
> 6. **README:**
>    - Tabelle «Was gebaut wird»: Zeile `web-ui` ergänzen. Beim `web-gateway` ergänzen, dass es die Seite ausliefert und `/api/…` ohne Token weiterleitet. Beim `chat-service` ergänzen, dass er `GET /history` anbietet.
>    - Abschnitt zum Starten: frischer Klon, `.env` aus `.env.example`, `docker compose up -d --build`, dann `http://localhost:8080`.
>    - Abschnitt zu den Tests: `.\mvnw clean test` und der Docker-Befehl für die Frontend-Tests aus den Globalen Vorgaben, je mit einem Satz, warum (Testcontainers braucht Docker auf dem Rechner, Node gibt es nur im Container).
>    - Abschnitt «Dokumente»: `docs/spec-chat-oberflaeche.md` und `docs/plan-chat-oberflaeche.md` mit je einem Satz, im Stil der Einträge zum batch-writer.

**Test:**

```powershell
docker compose up -d --build
docker compose ps --format "table {{.Service}}\t{{.Ports}}"
curl.exe -s -o NUL -w "%{http_code}" "http://localhost:8080/"
curl.exe -s "http://localhost:8080/api/history?roomId=9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061"
```

Erwartet: Alle Dienste laufen, nur `web-gateway` hat `0.0.0.0:8080->8080/tcp`. `/` antwortet mit `200`. `/api/history` liefert ein JSON-Array, ohne Token.

`curl.exe` statt `curl` steht hier bewusst, weil `curl` in Windows PowerShell 5 ein anderer Befehl ist. Für diese zwei `GET` ohne JSON-Körper reicht es.

Start ohne Datenbank:

```powershell
docker compose stop postgres
docker compose restart chat-service
Start-Sleep -Seconds 15
docker compose ps chat-service
curl.exe -s -o NUL -w "%{http_code}" "http://localhost:8080/api/history?roomId=9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061"
docker compose start postgres
```

Erwartet: Der chat-service läuft, `/api/history` antwortet mit `503`.

Repository:

```powershell
git ls-files | Select-String 'node_modules'
git ls-files | Select-String '(^|/)\.env$'
```

Erwartet: beide ohne Ausgabe.

**Geprüft und korrigiert:**

- Dockerfile, Build-Kontext und `.dockerignore` waren schon passend und sind nur geprüft, nicht geändert. Die Stufe `ui` ruft `npm ci` und `npm run build` auf, und seit Schritt 6 ist `build` nur noch `vite build`.
- `docker-compose.yml`: Der chat-service bekommt `POSTGRES_HOST`, `POSTGRES_DB`, `POSTGRES_USER` und `POSTGRES_PASSWORD`, aber kein `depends_on: postgres`. Der Grund steht als Kommentar dabei, mit Verweis auf Spec 3.4. Beim Gateway steht zusätzlich `CHAT_SERVICE_URL: http://chat-service:8080`. `.env.example` ist unverändert, weil keine neue `${…}`-Variable dazugekommen ist. `docker compose config` meldet genau ein `published:`.
- `CHAT_SERVICE_URL` steht direkt in Compose und nicht in der `.env`. Dies liegt daran, dass sie nicht geheim ist, auf jedem Rechner gleich ist und zur Architektur gehört: Sie muss zum Namen des Dienstes in derselben Datei passen. In die `.env` gehören nur Geheimnisse wie die Passwörter.
- README: Abschnitt «Starten» für einen frischen Klon, Abschnitt «Testen» mit `.\mvnw clean test` und dem Docker-Befehl für die web-ui, je mit Begründung, die Tabelle «Was gebaut wird» und die Einträge unter «Dokumente».
- `docker compose up -d --build` war in der Cloud-Umgebung der KI nicht möglich, weil das Keycloak-Image von quay.io dort gesperrt ist. Stattdessen hat die KI den Stack ohne Keycloak aus den Jars nachgebaut und S2 bis S7 mit Chromium in drei Fenstern durchgespielt. Das ersetzt die Abnahme in Schritt 12 nicht, S1 prüfe ich dort selbst.
- Dabei kam ein echter Fehler heraus: Beim Betreten eines stillen Raums wurde die Anzeige nie «verbunden». Spring schickt Status und Kopfzeilen eines `SseEmitter` erst mit dem ersten Byte. Ohne erstes Byte gab es also keine Kopfzeilen, kein `onopen` und keinen Verlauf. Korrektur: Der `StreamController` schickt beim Verbindungsaufbau die Kommentarzeile `:connected`, siehe «Änderungen nach dem Push». Neuer Test `sendsHeadersBeforeTheFirstMessage`, Gegenprobe ohne die Zeile: rot, «Ohne Nachricht kam keine Antwort». Danach alle 52 Tests des chat-service grün.
- Warum die Tests des Gateways den Fehler nicht gemerkt haben: Die Attrappe schickt ihre Kopfzeilen sofort (`FakeChatService.java:209`) und nahm damit genau das Gegenteil des echten Verhaltens an. Eine Attrappe prüft nur ihre eigene Annahme. Darum braucht ein Vertrag zwischen zwei Diensten einen Test auf jeder Seite.
- Kommt PostgreSQL erst nach dem Stream, zeigt die Seite «Verlauf zurzeit nicht verfügbar.», und der Verlauf erscheint erst beim nächsten `onopen`, weil `loadHistory` nur dort aufgerufen wird. Entscheidung: So lassen und in Spec 3.6 «Was nicht versprochen wird» festhalten. Verworfen wurde, bei 503 nach einigen Sekunden erneut zu laden. Dies liegt daran, dass der Fall selten ist, weil PostgreSQL meist vor dem chat-service bereit ist, und ein zusätzlicher Timer im Hook ein Extra wäre, das niemand prüft.

---

## Schritt 12 — Abnahme von Hand

**Ziel:** Die Szenarien S1 bis S8 aus Abschnitt 6 der Spezifikation sind von Hand gelaufen, und die automatischen Tests sind grün.

**Warum zuletzt:** S1 bis S7 brauchen den ganzen Stack und einen echten Browser. Das deckt kein Unit-Test ab.

**KI-Auftrag:** keiner. Die Szenarien führe ich selbst aus, so wie jemand, der den Chat zum ersten Mal benutzt.

**Test:** Zuerst die automatischen Tests, dann die Szenarien aus Abschnitt 6 der Spezifikation in dieser Reihenfolge: S1, S8, S2, S3, S4, S6, S7, S5. S5 kommt zuletzt, weil es den chat-service neu startet. Ergebnis jedes Szenarios mit Zahl unten eintragen.

```powershell
.\mvnw clean test
docker run --rm -v "${PWD}/web-ui:/app" -w /app node:22 sh -c "npm ci && npx vitest run"
```

**Geprüft und korrigiert:**

| Szenario | Gemessen | Erwartet | Ergebnis |
|---|---|---|---|
| Tests Backend | 106 Tests: chat-service 52, web-gateway 27, batch-writer 27; keine Fehler | alles grün, `BUILD SUCCESS` | Bestanden |
| Tests web-ui | 5 Testdateien, 30 Tests; alle grün, `MessageItem`- und `mergeMessages`-Pflichttests enthalten | alles grün, beide Pflichttests dabei | Bestanden |
| S1 | Frischer Klon von `origin/main` bei `61e085f`; `.env` aus `.env.example`. Alle 6 Dienste laufen; nur `web-gateway` veröffentlicht `0.0.0.0:8080->8080/tcp`; nach dem Start antworten `/` und `/api/history` mit 200; Startbildschirm zeigt Namensfeld und beide Räume. Der erste Aufruf von `/api/history` während des Starts erhielt 502. Das ist erwartet, der chat-service startete noch (Spec 3.7). `web-ui/package-lock.json` ist enthalten | frischer Klon mit `.env` aus `.env.example`, alle Dienste laufen, nur `web-gateway` mit `->`, Startbildschirm sichtbar | Bestanden |
| S8 | Quelltextdateien geprüft: Kommentare und sprechende Namen vorhanden. README beschreibt `.env`, Start und `localhost:8080`. `.env` und `node_modules` nicht getrackt; keine Treffer für `dangerouslySetInnerHTML`, `innerHTML` oder `Access-Control`; `overflow-wrap: anywhere` vorhanden | Kommentare und Namen ok, README vollständig, `.env` und `node_modules` 0 Treffer, kein `innerHTML`, `overflow-wrap` vorhanden, kein `Access-Control` | Bestanden |
| S2 | Leerer Name sperrt beide Räume. Prüfer sieht «Nachricht 1» bis «Nachricht 3» in richtiger Reihenfolge, jeweils mit Absender S2 und Uhrzeit | Räume gesperrt bei leerem Namen, 3 Nachrichten älteste oben, je «S2» und Uhrzeit | Bestanden |
| S3 | Anna → Ben: 113 ms, Anna → Carla: 116 ms; Ben → Anna: 121 ms, Ben → Carla: 133 ms (jeweils ab Klick auf «Senden» bis Anzeige im anderen Fenster). Jede Testnachricht steht genau einmal im jeweiligen Zielfenster; die sechs zuvor gesendeten Nachrichten ebenfalls je einmal. In beiden Fenstern stehen die eigenen Nachrichten rechts mit «Du» und die fremden links mit dem Namen des Absenders | 6 Nachrichten in beiden Fenstern, je nach ≤ 2 s, keine doppelt, eigene rechts mit «Du», fremde links mit Namen | Bestanden: alle gemessenen Übertragungen deutlich unter 2 s |
| S4 | Solange Carla in «Entwicklung» ist, sieht sie keine Nachrichten aus «Allgemein». Danach wechselt sie nach «Allgemein» ohne Neuladen; Name bleibt, Verlauf erscheint, und eine neue Nachricht aus «Allgemein» kommt nach dem Wechsel bei ihr an. Browser-Request-Tracking: Anfrage für «Entwicklung» endet beim Wechsel mit `ERR_ABORTED` (nicht mehr offen); für «Allgemein» bleibt genau eine Anfrage `pending` | Raum B zeigt nichts aus A, nach Wechsel Verlauf von A, neue Nachricht kommt an, kein Neuladen, 1 Stream offen | Bestanden: nach dem Wechsel genau 1 Stream offen |
| S6 | `<img src=x onerror=alert(1)>` erscheint wörtlich, kein Alert. Exakt 2000 «a» gesendet; Dokumentbreite bleibt 750/750. Leer und nur Leerzeichen: Senden deaktiviert, keine Requests | `<img>` als Text ohne Alert, 2000 «a» brechen um ohne Scrollbalken, Knopf gesperrt bei Leerzeichen | Bestanden |
| S7 | Bei gestopptem chat-service erscheint die rote Meldung; «S7 bleibt» bleibt im Feld und Senden wird wieder aktiv. Nach dem Start wird dieselbe Nachricht zugestellt | rote Meldung «Chat-Dienst nicht erreichbar», Text bleibt, «Senden» wieder verfügbar, nach Start klappt Senden | Bestanden |
| S5 | Beim Neustart beide Anzeigen grau, danach selbständig grün. Ein Sendeversuch während des Neustarts zeigte die Fehlermeldung, und der Text blieb im Feld. Ben sendet nach dem Neustart 2 Nachrichten, beide genau einmal bei Anna. Beide Fenster behalten den alten Verlauf vollständig, keine Nachricht doppelt | Anzeige grau, dann von selbst grün, beide Nachrichten genau einmal, alte Nachrichten vollständig | Bestanden |

---

## Abgleich mit der Spezifikation

| Festlegung | Wo in der Spec | Schritt |
|---|---|---|
| Neueste 50, älteste oben | 3.4 | 1 |
| `GET /history`, 400 bei ungültiger `roomId`, 503 ohne Datenbank | 3.4 | 2 |
| chat-service startet ohne Datenbank | 3.4 | 2, von Hand in 11 |
| `/api/…` und `/error` ohne Token | 3.7 | 3 |
| 400 bei ungültiger `roomId` kommt beim Browser an, nicht 401 | 3.7 | 4 |
| Weiterleitung Senden und Verlauf, Antworten unverändert | 3.1, 3.2 | 4 |
| 502 wenn chat-service fehlt, Handler nur im Chat-Controller | 3.7 | 4, 5 |
| Abbruch während des Streams: normales Ende statt 502 | 3.3 | 5 |
| Stream mit `exchange(…)`, Zeile für Zeile mit `flush()` | 3.3 | 5 |
| `Last-Event-ID` weiterreichen | 3.3 | 5 |
| Kein Zeitlimit im Gateway | 3.3 | 5 |
| Zwei feste Räume als Konstante | 3.5 | 6 |
| Doppelte erkennen mit Set, Pflichttest | 5.7 | 6 |
| Antworten zum alten Raum verwerfen | 5.4 | 6, 9 |
| Absender und Uhrzeit, «Du» bei eigenen | 4.2, 5.5 | 7 |
| Fremder Text als Text, Pflichttest | 5.9 | 7 |
| `overflow-wrap: anywhere` | 5.9 | 7 |
| Fehlertexte je Status, Text bleibt im Feld | 5.8 | 8 |
| Leere Nachricht gesperrt | 5.9 | 8 |
| Stream zuerst, Verlauf bei jedem `onopen` | 5.3, 5.6 | 9 |
| Neues EventSource nach 2 s bei `CLOSED` | 5.6 | 9 |
| Raumwechsel ohne Neuladen, aktuelles EventSource schliessen | 5.4 | 9, 10 |
| Name eingeben, Räume gesperrt bei leerem Namen | 4.1 | 10 |
| `senderId` einmal pro Fenster, nur im Arbeitsspeicher | 1.2, 5.2 | 10 |
| Keine Anmeldung, Keycloak-Code aus der web-ui entfernt | 1.2 | 6 |
| Zeitzone in der Setup-Datei, Befehle ohne `-e TZ` | 5.5, 6 | 6, 7 |
| Seite im Dockerfile gebaut (Stufe schon vorhanden, nur prüfen) | 2, 3.7 | 11 |
| Datenbank-Variablen, kein `depends_on: postgres` | 3.7 | 11 |
| Nur das Gateway veröffentlicht einen Port | 5.1 | 11 |
| README: Start und Tests | 5.10 | 11 |

| Szenario | Automatisch in | Von Hand in |
|---|---|---|
| S1 frischer Klon, nur Port 8080 | — | 11, 12 |
| S2 Name, Raum, Verlauf älteste oben | 1, 2, 7, 10 | 12 |
| S3 zwei Fenster, genau einmal, eigen und fremd | 6, 7 | 12 |
| S4 Raumwechsel ohne Neuladen | 6, 9, 10 | 12 |
| S5 chat-service neu gestartet | 4, 5, 9 | 12 |
| S6 `<img>`, lange Wörter, leere Nachricht | 7, 8 | 12 |
| S7 chat-service gestoppt | 4, 8 | 12 |
| S8 Kommentare, Namen, README, `.env`, `node_modules` | alle Schritte | 11, 12 |

---

## Änderungen nach dem Push

### Änderung (Schritt 1 und 2): yml-Block vorziehen, Testdaten wirklich schreiben

**Änderung (Schritt 1 und 2):**

- Der yml-Block aus Schritt 2, Punkt 3 kommt schon in Schritt 1.
- In Schritt 2 schreiben `HistoryControllerIntegrationTest` und `HistoryWithoutDatabaseIntegrationTest` ihre Daten wirklich in die Datenbank: `CREATE TABLE IF NOT EXISTS` einmal vor allen Tests, `TRUNCATE message` in `@BeforeEach`. Kein Zurückrollen.

**Änderungsgrund:**

- Mit `spring-boot-starter-jdbc` baut Spring beim Start eine DataSource. Ohne `spring.datasource.url` scheitert der Start, und 37 bestehende Tests wurden rot. Mit dem Block sind alle 45 grün.
- Bei `RANDOM_PORT` läuft der HTTP-Aufruf in einem anderen Thread mit eigener Verbindung. Er sieht keine Zeilen aus einer noch offenen Test-Transaktion und bekäme `[]`.

### Änderung (Schritt 5): kein `spring.mvc.async.request-timeout` im Gateway

**Änderung:** Die Einstellung `spring.mvc.async.request-timeout=-1` aus Schritt 5, Punkt 5 wird nicht gesetzt.

**Änderungsgrund:** Gegenprobe 3 mit `request-timeout: 5000`: Der 35-Sekunden-Test blieb grün. Die Einstellung gilt nur für asynchrone Antworten (zum Beispiel `SseEmitter` im chat-service). Der Stream-Endpunkt im Gateway ist `void` und schreibt synchron im Thread der Anfrage, also gibt es dort kein solches Zeitlimit. Spec 3.3 und 3.7 sind entsprechend angepasst. Zudem steht in Spec 3.3 neu, dass das Gateway die Kopfzeilen sofort mit `flushBuffer()` schickt, damit `onopen` auch in einem stillen Raum kommt.

### Änderung (Schritt 11): Kommentarzeile `:connected` im chat-service

**Änderung:** Der `StreamController` im chat-service schickt beim Verbindungsaufbau sofort die SSE-Kommentarzeile `:connected`. Neu ist dazu der Test `sendsHeadersBeforeTheFirstMessage` in `StreamIntegrationTest`. Spec 3.3 und 3.7 sind entsprechend ergänzt.

**Änderungsgrund:** Beim ersten Lauf im Browser blieb die Seite beim Betreten eines stillen Raums hängen, und die Anzeige wurde nie «verbunden». Spring schickt Status und Kopfzeilen eines `SseEmitter` erst mit dem ersten Byte. In einem stillen Raum bekam das Gateway vom chat-service deshalb gar keine Antwort und wartete in `exchange(…)`. Der Browser bekam nie `onopen`, und die Seite lud den Verlauf nicht. In Schritt 5 war angenommen worden, der chat-service schicke die Kopfzeilen sofort. Das war nicht gemessen. Die Attrappe im Gateway schickt sie sofort, darum hat kein Test des Gateways den Fehler gemerkt. EventSource ignoriert Kommentarzeilen, und die Zählungen aus Bewertung 2 prüfen nur `id:` und `data:`.

