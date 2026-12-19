// Der Text, den die Seite bei einem Fehler beim Senden zeigt (Spec 5.8).
//
// Die Seite liest den Körper der Fehlerantwort bewusst nicht aus. Der 400 von
// Spring ist JSON für Entwickler und kein Satz für Menschen. Darum hat jeder
// Status hier seinen eigenen, festen Text.
//
// 502 kommt vom Gateway selbst: Es erreicht den chat-service nicht.
// 503 kommt vom chat-service: Er erreicht den Broker nicht.
export function sendErrorText(status) {
  if (status === 400) {
    return "Nachricht darf nicht leer sein.";
  }
  if (status === 502) {
    return "Nachricht nicht gesendet: der Chat-Dienst ist nicht erreichbar.";
  }
  if (status === 503) {
    return "Nachricht nicht gesendet: der Broker ist nicht erreichbar.";
  }
  return "Nachricht nicht gesendet: unbekannter Fehler.";
}
