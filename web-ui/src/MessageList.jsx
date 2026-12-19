import MessageItem from "./MessageItem.jsx";

// Zeigt alle Nachrichten eines Raums untereinander, die älteste oben.
//
// Die Liste kommt schon sortiert und ohne Doppelte aus mergeMessages. Hier
// wird nur noch angezeigt. Die id dient als key: Daran erkennt React eine
// Nachricht wieder und zeichnet beim Eintreffen einer neuen nur diese neu.
export default function MessageList({ messages, ownSenderId }) {
  return (
    <div className="message-list">
      {messages.map((message) => (
        <MessageItem key={message.id} message={message} ownSenderId={ownSenderId} />
      ))}
    </div>
  );
}
