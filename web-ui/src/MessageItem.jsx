import { formatTime } from "./formatTime.js";
import "./chat.css";

// Zeigt eine einzelne Nachricht mit Absender und Uhrzeit (Spec 4.2, 5.5).
//
// Eigene Nachrichten stehen rechts in Hellblau mit «Du», fremde links in Grau
// mit dem Namen des Absenders. Ob eine Nachricht eigen ist, sagt nur der
// Vergleich der senderId. Der Server meldet das nicht.
//
// Der Inhalt steht als {message.content} im JSX. React macht daraus einen
// Textknoten, kein HTML. Fremder Text wie <img src=x onerror=alert(1)>
// erscheint deshalb wörtlich, und es wird nie Code ausgeführt (Spec 5.9).
export default function MessageItem({ message, ownSenderId }) {
  const isOwn = message.senderId === ownSenderId;
  const author = isOwn ? "Du" : message.senderName;
  const time = formatTime(message.sentAt);
  const header = author + " · " + time;
  const className = isOwn ? "message message-own" : "message message-foreign";

  return (
    <div className={className}>
      <div className="message-header">{header}</div>
      <div className="message-content">{message.content}</div>
    </div>
  );
}
