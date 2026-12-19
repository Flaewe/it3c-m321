import { ROOMS } from "./rooms.js";
import "./chat.css";

// Der Startbildschirm: Name eingeben, dann einen Raum wählen (Spec 4.1).
//
// Der Name liegt nicht hier, sondern in App. So steht er noch im Feld, wenn
// man aus einem Raum zurückkommt. Diese Komponente zeigt ihn nur an und meldet
// jede Änderung nach oben.
//
// Die Raum-Knöpfe sind gesperrt, solange der Name leer ist oder nur aus
// Leerzeichen besteht. Ohne Namen hätte eine Nachricht keinen Absender (S2).
export default function StartScreen({ name, onNameChange, onSelectRoom }) {
  const isNameMissing = name.trim() === "";

  // Meldet jede Eingabe im Namensfeld an App.
  function handleNameChange(event) {
    onNameChange(event.target.value);
  }

  return (
    <div className="start-screen">
      <h1>Chat</h1>
      <label className="start-label">
        Dein Name
        <input type="text" value={name} onChange={handleNameChange} />
      </label>
      <p className="start-label">Raum wählen</p>
      {ROOMS.map((room) => (
        <button
          key={room.id}
          className="room-button"
          disabled={isNameMissing}
          onClick={() => onSelectRoom(room.id)}
        >
          {room.name}
        </button>
      ))}
    </div>
  );
}
