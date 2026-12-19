// Fügt neue Nachrichten ohne Doppelte in die angezeigte Liste ein (Spec 5.7).
//
// Doppelte entstehen an der Grenze zwischen Stream und Verlauf: Eine Nachricht
// kommt live über den Stream und kurz darauf noch einmal im Verlauf. Nach einer
// Neuverbindung kommt der ganze Verlauf sogar noch einmal. Nur die Seite weiss,
// was sie schon zeigt. Darum erkennt sie die Doppelten selbst, an der id.
//
// Die Funktion verändert nichts, was hereinkommt, sondern gibt eine neue Liste
// und ein neues Set zurück. React merkt eine Änderung nur, wenn ein neues Objekt
// kommt. Würde man die alte Liste verändern, bliebe der Bildschirm stehen.
//
// shownMessages:    die Nachrichten, die gerade angezeigt werden
// seenIds:          ein Set mit den ids dieser Nachrichten
// incomingMessages: neue Nachrichten, aus dem Stream oder aus dem Verlauf
// currentRoomId:    der Raum, der gerade offen ist
//
// Rückgabe: { messages, seenIds }, die Liste sortiert nach sentAt, älteste oben.
export function mergeMessages(shownMessages, seenIds, incomingMessages, currentRoomId) {
  const messages = [...shownMessages];
  const nextSeenIds = new Set(seenIds);

  for (const message of incomingMessages) {
    // Eine Antwort zum alten Raum kann noch ankommen, wenn der Benutzer
    // schon im neuen ist (Spec 5.4). Sie gehört nicht hierher.
    if (message.roomId !== currentRoomId) {
      continue;
    }
    if (nextSeenIds.has(message.id)) {
      continue;
    }
    messages.push(message);
    nextSeenIds.add(message.id);
  }

  messages.sort(compareBySentAt);
  return { messages, seenIds: nextSeenIds };
}

// Vergleicht zwei Nachrichten nach ihrem Zeitpunkt, die ältere zuerst.
//
// sentAt wird als Datum gelesen und nicht als Text verglichen. Als Text wäre
// "09:16:00Z" grösser als "09:16:00.5Z", weil "Z" nach "." kommt, obwohl es
// früher ist. Sind zwei Zeitpunkte gleich, bleibt ihre Reihenfolge, wie sie ist.
function compareBySentAt(first, second) {
  const firstTime = Date.parse(first.sentAt);
  const secondTime = Date.parse(second.sentAt);
  return firstTime - secondTime;
}
