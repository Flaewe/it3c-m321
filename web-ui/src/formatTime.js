// Macht aus sentAt die Uhrzeit, die über einer Nachricht steht (Spec 5.5).
//
// sentAt kommt als UTC vom Server, zum Beispiel "2026-12-18T09:15:30.123456Z".
// Angezeigt wird die Ortszeit des Browsers, in der Schweiz also «10:15».
// Stunden und Minuten genügen: Im Chat will man wissen, wann etwas kam, nicht
// auf die Sekunde genau.
export function formatTime(sentAt) {
  const date = new Date(sentAt);
  return date.toLocaleTimeString("de-CH", { hour: "2-digit", minute: "2-digit" });
}
