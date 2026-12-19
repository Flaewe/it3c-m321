import { useEffect, useRef, useState } from "react";
import { mergeMessages } from "./mergeMessages.js";

// Was die Verbindungsanzeige zeigt (Spec 5.6). Der Bildschirm färbt
// STATUS_CONNECTED grün und alles andere grau.
export const STATUS_CONNECTING = "verbinde…";
export const STATUS_CONNECTED = "verbunden";
export const STATUS_RECONNECTING = "Verbindung unterbrochen, verbinde neu…";

// So lange wartet die Seite, bevor sie nach einem endgültigen Abbruch selbst
// ein neues EventSource öffnet (Spec 5.6, Fall 2).
const RETRY_DELAY_MILLIS = 2000;

// So viele Nachrichten holt die Seite aus dem Verlauf (Spec 3.4).
const HISTORY_LIMIT = 50;

// Hält die Nachrichten eines Raums aktuell: Stream öffnen, Verlauf laden,
// nach einem Abbruch neu verbinden (Spec 5.3, 5.4, 5.6).
//
// Gibt { messages, status, historyUnavailable } zurück. Die Liste und das Set
// der gesehenen ids ändern sich nur über mergeMessages. So gibt es keine
// Doppelten, egal ob eine Nachricht aus dem Stream oder aus dem Verlauf kommt.
//
// Wechselt roomId, räumt React den alten Effekt auf und startet einen neuen.
// Dabei wird der alte Stream geschlossen und die Liste geleert (Spec 5.4).
export function useRoomStream(roomId) {
  const [view, setView] = useState({ messages: [], seenIds: new Set() });
  const [status, setStatus] = useState(STATUS_CONNECTING);
  const [historyUnavailable, setHistoryUnavailable] = useState(false);

  // Das jeweils aktuelle EventSource. Nach einer Neuverbindung bei CLOSED gibt
  // es ein zweites, und das Aufräumen muss genau dieses schliessen. Würde es
  // nur das erste schliessen, bliebe nach dem Raumwechsel ein Stream offen,
  // und S4 verlangt genau einen.
  const sourceRef = useRef(null);
  const retryTimerRef = useRef(null);

  useEffect(() => {
    // Wird beim Aufräumen false. Antworten, die danach noch ankommen, gehören
    // zum alten Raum und werden nicht mehr eingefügt (Spec 5.4).
    let active = true;

    // Betreten (Spec 5.3): zuerst Liste und Set leeren, dann den Stream öffnen.
    setView({ messages: [], seenIds: new Set() });
    setStatus(STATUS_CONNECTING);
    setHistoryUnavailable(false);

    // Fügt Nachrichten aus Stream oder Verlauf über mergeMessages ein.
    function addMessages(incomingMessages) {
      setView((previous) => mergeMessages(previous.messages, previous.seenIds, incomingMessages, roomId));
    }

    // Lädt den Verlauf. Läuft nach jedem onopen, nicht nur beim ersten: Nach
    // einem Neustart des chat-service kennt der Stream die alten Nachrichten
    // nicht mehr, die Datenbank aber schon (Spec 5.6).
    async function loadHistory() {
      try {
        const url = "/api/history?roomId=" + roomId + "&limit=" + HISTORY_LIMIT;
        const response = await fetch(url);
        if (!active) {
          return;
        }
        if (response.status !== 200) {
          // 503: Datenbank weg. Die Liste bleibt, wie sie ist (Spec 5.3).
          setHistoryUnavailable(true);
          return;
        }
        const history = await response.json();
        if (!active) {
          return;
        }
        addMessages(history);
        setHistoryUnavailable(false);
      } catch (error) {
        // Keine Antwort, zum Beispiel weil das Gateway weg ist. Beim nächsten
        // onopen versucht es die Seite wieder.
        if (active) {
          setHistoryUnavailable(true);
        }
      }
    }

    // Öffnet ein EventSource für den Raum und hängt die drei Handler an.
    // Läuft beim Betreten und nach einem endgültigen Abbruch noch einmal.
    function openStream() {
      const streamUrl = "/api/stream?roomId=" + roomId;
      const source = new EventSource(streamUrl);
      sourceRef.current = source;

      // Erst wenn der Stream offen ist, wird der Verlauf geladen. So geht in
      // der Lücke zwischen beiden keine Nachricht verloren (Spec 5.3).
      source.onopen = () => {
        setStatus(STATUS_CONNECTED);
        loadHistory();
      };

      // Jede Nachricht aus dem Stream ist das JSON aus Spec 3.3.
      source.onmessage = (event) => {
        const message = JSON.parse(event.data);
        addMessages([message]);
      };

      // EventSource kennt zwei Arten von Fehlern (Spec 5.6):
      // - CONNECTING: Die offene Verbindung ist abgebrochen. Der Browser
      //   verbindet von selbst neu und schickt dabei Last-Event-ID mit. Die
      //   Seite muss nur die Anzeige umstellen.
      // - CLOSED: Ein Versuch ist mit einem Fehler-Status gescheitert, zum
      //   Beispiel 502, weil der chat-service noch startet. Dann gibt der
      //   Browser für immer auf, und die Seite öffnet nach 2 Sekunden selbst
      //   ein neues EventSource. Scheitert auch das, beginnt es von vorne.
      source.onerror = () => {
        setStatus(STATUS_RECONNECTING);
        if (source.readyState === EventSource.CLOSED) {
          retryTimerRef.current = setTimeout(openStream, RETRY_DELAY_MILLIS);
        }
      };
    }

    openStream();

    // Verlassen oder Raumwechsel (Spec 5.4): das aktuelle EventSource
    // schliessen und eine geplante Neuverbindung abbrechen.
    return () => {
      active = false;
      clearTimeout(retryTimerRef.current);
      sourceRef.current.close();
    };
  }, [roomId]);

  return { messages: view.messages, status, historyUnavailable };
}
