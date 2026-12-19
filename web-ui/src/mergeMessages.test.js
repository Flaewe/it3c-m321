import { describe, expect, test } from "vitest";
import { mergeMessages } from "./mergeMessages.js";
import { ROOMS } from "./rooms.js";

// Prüft das Erkennen der Doppelten (Spec 5.7), ohne Browser, ohne Server und
// ohne React. Die Funktion bekommt Listen hinein und gibt Listen heraus.

const ROOM_A = ROOMS[0].id;
const ROOM_B = ROOMS[1].id;

// Baut eine Nachricht wie aus dem Vertrag (Spec 3.4). Die Minute bestimmt
// sentAt, damit die Reihenfolge im Test leicht zu lesen ist.
function message(id, minute, roomId = ROOM_A) {
  const paddedMinute = String(minute).padStart(2, "0");
  return {
    id,
    roomId,
    senderId: "web-anna",
    senderName: "Anna",
    content: "Nachricht " + id,
    sentAt: "2026-12-18T09:" + paddedMinute + ":00.123456Z",
  };
}

// Sammelt die ids einer Liste, damit man sie mit einer Erwartung vergleichen kann.
function idsOf(messages) {
  const ids = [];
  for (const shown of messages) {
    ids.push(shown.id);
  }
  return ids;
}

describe("mergeMessages", () => {
  // Pflichttest aus Teil D: Stream und Verlauf überlappen, und nach einer
  // Neuverbindung kommt der ganze Verlauf noch einmal (Spec 5.6, 5.7).
  test("nach einer Neuverbindung keine Doppelten", () => {
    const liveMessages = [message("m4", 4), message("m5", 5)];
    const history = [message("m1", 1), message("m2", 2), message("m3", 3), message("m4", 4), message("m5", 5)];
    const historyAfterReconnect = [...history, message("m6", 6)];

    const afterLive = mergeMessages([], new Set(), liveMessages, ROOM_A);
    const afterHistory = mergeMessages(afterLive.messages, afterLive.seenIds, history, ROOM_A);
    const afterReconnect = mergeMessages(afterHistory.messages, afterHistory.seenIds, historyAfterReconnect, ROOM_A);

    const ids = idsOf(afterReconnect.messages);
    expect(ids).toEqual(["m1", "m2", "m3", "m4", "m5", "m6"]);
    expect(afterReconnect.seenIds.size).toBe(6);
  });

  // Eine Antwort zum alten Raum darf im neuen nicht erscheinen (Spec 5.4).
  test("eine Nachricht aus einem anderen Raum wird verworfen", () => {
    const incoming = [message("a1", 1, ROOM_A), message("b1", 2, ROOM_B)];

    const result = mergeMessages([], new Set(), incoming, ROOM_A);

    const ids = idsOf(result.messages);
    expect(ids).toEqual(["a1"]);
    expect(result.seenIds.has("b1")).toBe(false);
  });

  // Der Stream ist zuerst offen. Eine Live-Nachricht kann also vor dem Verlauf
  // ankommen und muss danach trotzdem an ihrer Stelle stehen (Spec 5.3).
  test("eine Live-Nachricht vor dem Verlauf steht danach an der richtigen Stelle", () => {
    const liveMessage = message("m2", 2);
    const history = [message("m1", 1), message("m3", 3)];

    const afterLive = mergeMessages([], new Set(), [liveMessage], ROOM_A);
    const afterHistory = mergeMessages(afterLive.messages, afterLive.seenIds, history, ROOM_A);

    const ids = idsOf(afterHistory.messages);
    expect(ids).toEqual(["m1", "m2", "m3"]);
  });

  // React merkt eine Änderung nur an einem neuen Objekt. Darum darf die
  // Funktion weder die Liste noch das Set verändern, die sie bekommt.
  test("die übergebene Liste und das übergebene Set bleiben unverändert", () => {
    const shownMessages = [message("m1", 1)];
    const seenIds = new Set(["m1"]);

    const result = mergeMessages(shownMessages, seenIds, [message("m2", 2)], ROOM_A);

    expect(shownMessages).toHaveLength(1);
    expect(seenIds.size).toBe(1);
    expect(result.messages).not.toBe(shownMessages);
    expect(result.seenIds).not.toBe(seenIds);
    expect(result.messages).toHaveLength(2);
  });
});
