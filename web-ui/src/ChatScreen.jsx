import Composer from "./Composer.jsx";
import MessageList from "./MessageList.jsx";
import { ROOMS } from "./rooms.js";
import { STATUS_CONNECTED, useRoomStream } from "./useRoomStream.js";
import "./chat.css";

// Der Chat-Bildschirm eines Raums (Spec 4.2): Kopfzeile, Nachrichten und
// Eingabefeld.
//
// Stream, Verlauf und Neuverbindung stecken in useRoomStream. Wechselt die
// roomId, schliesst der Hook den alten Stream und öffnet einen neuen, ohne
// dass die Seite neu lädt (Spec 5.4).
//
// Die senderId kommt von App und entsteht nicht hier. Diese Komponente
// verschwindet bei «◄ Räume» und entsteht beim nächsten Raum neu. Eine
// senderId von hier wäre danach eine andere, und die eigenen Nachrichten von
// vorhin erschienen plötzlich als fremd.
export default function ChatScreen({ roomId, name, senderId, onLeave }) {
  const { messages, status, historyUnavailable } = useRoomStream(roomId);
  const roomName = findRoomName(roomId);
  const statusClassName = status === STATUS_CONNECTED ? "status status-connected" : "status status-waiting";

  return (
    <div className="chat-screen">
      <div className="chat-header">
        <button className="back-button" onClick={onLeave}>
          ◄ Räume
        </button>
        <span className="room-name">{roomName}</span>
        <span className="own-name">{name}</span>
      </div>
      <div className={statusClassName}>● {status}</div>
      {historyUnavailable && <div className="history-unavailable">Verlauf zurzeit nicht verfügbar.</div>}
      <MessageList messages={messages} ownSenderId={senderId} />
      <Composer roomId={roomId} senderId={senderId} senderName={name} />
    </div>
  );
}

// Sucht den Namen eines Raums für die Kopfzeile.
function findRoomName(roomId) {
  for (const room of ROOMS) {
    if (room.id === roomId) {
      return room.name;
    }
  }
  return "";
}
