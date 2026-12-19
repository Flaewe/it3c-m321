import { useState } from "react";
import { sendErrorText } from "./sendErrorText.js";
import "./chat.css";

// Der Text, wenn fetch gar keine Antwort bekommt, zum Beispiel weil das
// Gateway selbst weg ist. Dann gibt es keinen Status (Spec 5.8).
const NETWORK_ERROR_TEXT = "Verbindung zum Server nicht möglich.";

// Das Eingabefeld mit dem «Senden»-Knopf (Spec 4.2, 5.8, 5.9).
//
// Bei einem Fehler bleibt der Text im Feld stehen, und darüber erscheint in
// Rot, was schiefging. So muss niemand seine Nachricht neu schreiben, wenn der
// chat-service gerade neu startet (S7). Nach der Antwort ist «Senden» wieder
// verfügbar.
//
// Die gesendete Nachricht erscheint nicht hier, sondern kommt wie jede andere
// über den Stream zurück. So gibt es nur einen Weg in die Liste.
export default function Composer({ roomId, senderId, senderName }) {
  const [text, setText] = useState("");
  const [sending, setSending] = useState(false);
  const [errorText, setErrorText] = useState("");

  // Gesperrt bei leerem Text oder nur Leerzeichen (Spec 5.9), und solange ein
  // Request läuft, damit niemand dieselbe Nachricht zweimal abschickt (Spec 5.8).
  const isEmpty = text.trim() === "";
  const isDisabled = isEmpty || sending;

  // Schickt die Nachricht ab. Läuft beim Klick auf «Senden» und bei Enter im
  // Feld, weil beides das Formular abschickt.
  async function handleSubmit(event) {
    event.preventDefault();
    if (isDisabled) {
      return;
    }

    setSending(true);
    try {
      const response = await postMessage(roomId, senderId, senderName, text);
      if (response.status === 202) {
        setText("");
        setErrorText("");
      } else {
        const message = sendErrorText(response.status);
        setErrorText(message);
      }
    } catch (error) {
      setErrorText(NETWORK_ERROR_TEXT);
    } finally {
      setSending(false);
    }
  }

  // Übernimmt jede Eingabe in den State, damit Knopf und Senden den
  // aktuellen Text kennen.
  function handleChange(event) {
    setText(event.target.value);
  }

  return (
    <form className="composer" onSubmit={handleSubmit}>
      {errorText !== "" && <div className="send-error">{errorText}</div>}
      <input
        className="composer-input"
        type="text"
        aria-label="Nachricht"
        placeholder="Text…"
        value={text}
        onChange={handleChange}
      />
      <button type="submit" disabled={isDisabled}>
        Senden
      </button>
    </form>
  );
}

// Schickt eine Nachricht an das Gateway, im Format aus Spec 3.2.
//
// Wirft fetch, kam gar keine Antwort. Jeder Status, auch 400 oder 502, ist
// dagegen eine Antwort und wird nicht geworfen.
async function postMessage(roomId, senderId, senderName, content) {
  const body = JSON.stringify({ roomId, senderId, senderName, content });
  return fetch("/api/messages", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body,
  });
}
