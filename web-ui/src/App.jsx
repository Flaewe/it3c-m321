import { useState } from "react";
import ChatScreen from "./ChatScreen.jsx";
import StartScreen from "./StartScreen.jsx";

// Erzeugt die Absender-ID dieses Fensters (Spec 5.2).
//
// Jedes Fenster bekommt eine eigene Zufalls-ID. So sind zwei Fenster mit dem
// Namen «Anna» trotzdem verschieden, und jedes erkennt nur seine eigenen
// Nachrichten als «Du».
//
// crypto.randomUUID gibt es nur in «sicheren Kontexten», also über https oder
// auf localhost. http://localhost:8080 zählt dazu.
function createSenderId() {
  const uuid = crypto.randomUUID();
  return "web-" + uuid;
}

// Die Wurzel der Chat-Oberfläche. Sie entscheidet, welcher Bildschirm zu
// sehen ist, und hält, was beide Bildschirme brauchen (Spec 4.1, 4.2).
//
// Name, Raum und senderId liegen nur im Arbeitsspeicher. Nichts kommt in
// localStorage oder in ein Cookie (Spec 1.2). Nach einem Neuladen beginnt
// alles von vorne.
export default function App() {
  const [name, setName] = useState("");
  const [currentRoomId, setCurrentRoomId] = useState(null);

  // Mit einer Funktion statt eines Werts: React ruft createSenderId nur beim
  // ersten Rendern auf. Danach bleibt die senderId gleich, auch beim
  // Raumwechsel.
  const [senderId] = useState(createSenderId);

  // «◄ Räume»: nur der Raum wird zurückgesetzt. Name und senderId bleiben.
  function leaveRoom() {
    setCurrentRoomId(null);
  }

  if (currentRoomId === null) {
    return <StartScreen name={name} onNameChange={setName} onSelectRoom={setCurrentRoomId} />;
  }

  const trimmedName = name.trim();
  return <ChatScreen roomId={currentRoomId} name={trimmedName} senderId={senderId} onLeave={leaveRoom} />;
}
