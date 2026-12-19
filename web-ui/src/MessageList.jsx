import { useEffect, useRef } from "react";
import MessageItem from "./MessageItem.jsx";

// Zeigt alle Nachrichten eines Raums untereinander, die älteste oben.
//
// Die Liste kommt schon sortiert und ohne Doppelte aus mergeMessages. Hier
// wird nur noch angezeigt. Die id dient als key: Daran erkennt React eine
// Nachricht wieder und zeichnet beim Eintreffen einer neuen nur diese neu.
export default function MessageList({ messages, ownSenderId }) {
  const listRef = useRef(null);

  // Nach jeder Änderung der Liste ans Ende scrollen. Neue Nachrichten kommen
  // unten dazu. Ohne das läge eine neue Nachricht nach 50 Nachrichten aus dem
  // Verlauf unterhalb des sichtbaren Bereichs, und man sähe sie nicht (S3).
  useEffect(() => {
    const list = listRef.current;
    list.scrollTop = list.scrollHeight;
  }, [messages]);

  return (
    <div className="message-list" ref={listRef}>
      {messages.map((message) => (
        <MessageItem key={message.id} message={message} ownSenderId={ownSenderId} />
      ))}
    </div>
  );
}
