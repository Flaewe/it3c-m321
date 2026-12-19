import { act, renderHook, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, test, vi } from "vitest";
import { ROOMS } from "./rooms.js";
import { STATUS_CONNECTED, STATUS_RECONNECTING, useRoomStream } from "./useRoomStream.js";

// Prüft Stream, Verlauf und Neuverbindung (Spec 5.3, 5.4, 5.6), ohne Browser
// und ohne Server.
//
// EventSource wird durch FakeEventSource ersetzt. Der Test entscheidet selbst,
// wann der Stream offen ist, wann eine Nachricht kommt und wann er abbricht.
// fetch wird durch eine Attrappe ersetzt, die den Verlauf liefert.

const ROOM_A = ROOMS[0].id;
const ROOM_B = ROOMS[1].id;

// Eine Attrappe für EventSource. Sie merkt sich jede erzeugte Instanz, damit
// der Test zählen kann, wie viele Streams geöffnet wurden.
class FakeEventSource {
  static CONNECTING = 0;
  static OPEN = 1;
  static CLOSED = 2;
  static instances = [];

  constructor(url) {
    this.url = url;
    this.readyState = FakeEventSource.CONNECTING;
    this.closed = false;
    FakeEventSource.instances.push(this);
  }

  // Wie EventSource.close(): Der Stream ist danach zu.
  close() {
    this.readyState = FakeEventSource.CLOSED;
    this.closed = true;
  }

  // Stellt nach, dass der Server den Stream angenommen hat.
  open() {
    this.readyState = FakeEventSource.OPEN;
    this.onopen();
  }

  // Stellt nach, dass eine Nachricht über den Stream kommt.
  receive(message) {
    const data = JSON.stringify(message);
    this.onmessage({ data });
  }

  // Stellt einen Fehler nach, mit dem readyState, den der Browser dann hätte.
  fail(readyState) {
    this.readyState = readyState;
    this.onerror();
  }
}

// Baut eine Nachricht wie aus dem Vertrag (Spec 3.4).
function message(id, minute, roomId = ROOM_A) {
  const paddedMinute = String(minute).padStart(2, "0");
  return {
    id,
    roomId,
    senderId: "web-anna",
    senderName: "Anna",
    content: "Nachricht " + id,
    sentAt: "2026-12-18T09:" + paddedMinute + ":00Z",
  };
}

// Eine Antwort von fetch mit Status und, bei 200, dem Verlauf als JSON.
function historyResponse(status, history) {
  return { status, json: async () => history };
}

// Ersetzt fetch durch eine Attrappe, die jedes Mal mit dieser Antwort kommt.
function stubHistory(status, history) {
  const fakeFetch = vi.fn().mockResolvedValue(historyResponse(status, history));
  vi.stubGlobal("fetch", fakeFetch);
  return fakeFetch;
}

// Startet den Hook für einen Raum. rerender wechselt später den Raum.
function renderRoomStream(roomId) {
  return renderHook((props) => useRoomStream(props.roomId), { initialProps: { roomId } });
}

// Sammelt die ids der angezeigten Nachrichten.
function idsOf(messages) {
  const ids = [];
  for (const shown of messages) {
    ids.push(shown.id);
  }
  return ids;
}

// Die Streams, die noch offen sind. Zu ist ein Stream, wenn die Seite close()
// aufgerufen hat oder wenn der Browser ihn nach einem Fehler mit CLOSED
// aufgegeben hat. In beiden Fällen ist readyState CLOSED.
function openSources() {
  const open = [];
  for (const source of FakeEventSource.instances) {
    if (source.readyState !== FakeEventSource.CLOSED) {
      open.push(source);
    }
  }
  return open;
}

beforeEach(() => {
  FakeEventSource.instances = [];
  vi.stubGlobal("EventSource", FakeEventSource);
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("useRoomStream", () => {
  // Zuerst der Stream, erst bei onopen der Verlauf (Spec 5.3).
  test("der Verlauf wird erst nach onopen geladen", async () => {
    const fakeFetch = stubHistory(200, [message("m1", 1), message("m2", 2)]);
    const { result } = renderRoomStream(ROOM_A);
    const source = FakeEventSource.instances[0];

    expect(source.url).toBe("/api/stream?roomId=" + ROOM_A);
    expect(fakeFetch).not.toHaveBeenCalled();

    act(() => {
      source.open();
    });

    await waitFor(() => {
      const ids = idsOf(result.current.messages);
      expect(ids).toEqual(["m1", "m2"]);
    });
    expect(fakeFetch).toHaveBeenCalledWith("/api/history?roomId=" + ROOM_A + "&limit=50");
  });

  // Nach jedem onopen kommt der Verlauf noch einmal, und es gibt keine
  // Doppelten (Spec 5.6, 5.7).
  test("nach einem zweiten onopen wird der Verlauf noch einmal geladen, ohne Doppelte", async () => {
    const fakeFetch = vi.fn()
      .mockResolvedValueOnce(historyResponse(200, [message("m1", 1), message("m2", 2)]))
      .mockResolvedValueOnce(historyResponse(200, [message("m1", 1), message("m2", 2), message("m3", 3)]));
    vi.stubGlobal("fetch", fakeFetch);
    const { result } = renderRoomStream(ROOM_A);
    const source = FakeEventSource.instances[0];

    act(() => {
      source.open();
    });
    await waitFor(() => {
      expect(result.current.messages).toHaveLength(2);
    });
    act(() => {
      source.fail(FakeEventSource.CONNECTING);
      source.open();
    });

    await waitFor(() => {
      const ids = idsOf(result.current.messages);
      expect(ids).toEqual(["m1", "m2", "m3"]);
    });
    expect(fakeFetch).toHaveBeenCalledTimes(2);
  });

  // Fehler mit CLOSED: Der Browser gibt auf, die Seite öffnet nach genau
  // 2 Sekunden selbst ein neues EventSource (Spec 5.6, Fall 2).
  test("onerror mit CLOSED öffnet nach 2000 ms genau ein neues EventSource", () => {
    vi.useFakeTimers();
    stubHistory(200, []);
    renderRoomStream(ROOM_A);
    const source = FakeEventSource.instances[0];

    act(() => {
      source.fail(FakeEventSource.CLOSED);
    });
    act(() => {
      vi.advanceTimersByTime(1999);
    });
    expect(FakeEventSource.instances).toHaveLength(1);

    act(() => {
      vi.advanceTimersByTime(1);
    });
    expect(FakeEventSource.instances).toHaveLength(2);
  });

  // Fehler mit CONNECTING: Der Browser verbindet selbst neu. Die Seite darf
  // kein zweites EventSource öffnen (Spec 5.6, Fall 1).
  test("onerror mit CONNECTING öffnet auch nach 5000 ms kein neues EventSource", () => {
    vi.useFakeTimers();
    stubHistory(200, []);
    renderRoomStream(ROOM_A);
    const source = FakeEventSource.instances[0];

    act(() => {
      source.fail(FakeEventSource.CONNECTING);
    });
    act(() => {
      vi.advanceTimersByTime(5000);
    });

    expect(FakeEventSource.instances).toHaveLength(1);
  });

  // Die Anzeige folgt dem Stream: grau bei einem Fehler, grün bei onopen.
  test("die Statusanzeige wechselt bei onerror und onopen", async () => {
    stubHistory(200, []);
    const { result } = renderRoomStream(ROOM_A);
    const source = FakeEventSource.instances[0];

    act(() => {
      source.fail(FakeEventSource.CONNECTING);
    });
    expect(result.current.status).toBe(STATUS_RECONNECTING);

    act(() => {
      source.open();
    });
    expect(result.current.status).toBe(STATUS_CONNECTED);
    await waitFor(() => {
      expect(result.current.historyUnavailable).toBe(false);
    });
  });

  // Verlauf mit 503: Der Hinweis erscheint, die Live-Nachrichten bleiben (Spec 5.3).
  test("Verlauf mit 503 setzt historyUnavailable, Live-Nachrichten bleiben", async () => {
    stubHistory(503, null);
    const { result } = renderRoomStream(ROOM_A);
    const source = FakeEventSource.instances[0];

    act(() => {
      source.receive(message("live", 5));
      source.open();
    });

    await waitFor(() => {
      expect(result.current.historyUnavailable).toBe(true);
    });
    const ids = idsOf(result.current.messages);
    expect(ids).toEqual(["live"]);
  });

  // Raumwechsel von B nach A: Der Stream von B ist zu, und ein Verlauf von B,
  // der erst nach dem Wechsel ankommt, erscheint nicht in A (Spec 5.4).
  test("Raumwechsel von B nach A: B ist geschlossen, später Verlauf von B erscheint nicht", async () => {
    let answerHistoryOfB;
    const pendingHistoryOfB = new Promise((resolve) => {
      answerHistoryOfB = resolve;
    });
    const fakeFetch = vi.fn()
      .mockReturnValueOnce(pendingHistoryOfB)
      .mockResolvedValue(historyResponse(200, [message("a1", 1)]));
    vi.stubGlobal("fetch", fakeFetch);
    const { result, rerender } = renderRoomStream(ROOM_B);
    const sourceOfB = FakeEventSource.instances[0];
    act(() => {
      sourceOfB.open();
    });

    rerender({ roomId: ROOM_A });
    const sourceOfA = FakeEventSource.instances[1];
    act(() => {
      sourceOfA.open();
    });
    await waitFor(() => {
      const ids = idsOf(result.current.messages);
      expect(ids).toEqual(["a1"]);
    });

    await act(async () => {
      answerHistoryOfB(historyResponse(200, [message("b1", 2, ROOM_B)]));
    });

    expect(sourceOfB.closed).toBe(true);
    expect(sourceOfA.closed).toBe(false);
    const ids = idsOf(result.current.messages);
    expect(ids).toEqual(["a1"]);
  });

  // historyUnavailable hat keine roomId, die mergeMessages prüfen könnte. Ein
  // verspäteter 503 aus Raum B darf den Hinweis in Raum A nicht setzen. Das
  // verhindert die Prüfung auf active in loadHistory.
  test("ein verspäteter 503 aus dem alten Raum setzt im neuen keinen Hinweis", async () => {
    let answerHistoryOfB;
    const pendingHistoryOfB = new Promise((resolve) => {
      answerHistoryOfB = resolve;
    });
    const fakeFetch = vi.fn()
      .mockReturnValueOnce(pendingHistoryOfB)
      .mockResolvedValue(historyResponse(200, [message("a1", 1)]));
    vi.stubGlobal("fetch", fakeFetch);
    const { result, rerender } = renderRoomStream(ROOM_B);
    const sourceOfB = FakeEventSource.instances[0];
    act(() => {
      sourceOfB.open();
    });

    rerender({ roomId: ROOM_A });
    const sourceOfA = FakeEventSource.instances[1];
    act(() => {
      sourceOfA.open();
    });
    await waitFor(() => {
      expect(result.current.messages).toHaveLength(1);
    });

    await act(async () => {
      answerHistoryOfB(historyResponse(503, null));
    });

    expect(result.current.historyUnavailable).toBe(false);
  });

  // Nach einer Neuverbindung bei CLOSED gibt es ein zweites EventSource. Auch
  // dieses muss beim Raumwechsel zugehen. Offen ist danach nur der neue Raum.
  test("Raumwechsel nach einer Neuverbindung schliesst auch das zweite EventSource", () => {
    vi.useFakeTimers();
    stubHistory(200, []);
    const { rerender } = renderRoomStream(ROOM_B);
    const firstSourceOfB = FakeEventSource.instances[0];

    act(() => {
      firstSourceOfB.fail(FakeEventSource.CLOSED);
    });
    act(() => {
      vi.advanceTimersByTime(2000);
    });
    const secondSourceOfB = FakeEventSource.instances[1];

    rerender({ roomId: ROOM_A });

    expect(secondSourceOfB.closed).toBe(true);
    const stillOpen = openSources();
    expect(stillOpen).toHaveLength(1);
    expect(stillOpen[0].url).toBe("/api/stream?roomId=" + ROOM_A);
  });
});
