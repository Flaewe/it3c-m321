import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, test, vi } from "vitest";
import App from "./App.jsx";

// Prüft den Ablauf zwischen den zwei Bildschirmen (Spec 4.1, 4.2, 5.2, 5.4).
//
// EventSource, fetch und crypto.randomUUID werden ersetzt. Der Stream öffnet
// sich hier nie. Für diesen Test zählt nur, welcher Bildschirm zu sehen ist,
// was im Namensfeld steht und welche senderId beim Senden mitgeht.

const FIXED_UUID = "7c1e4b2a-5d3f-4e8a-9b6c-2f1d0e9a8b7c";

// Eine Attrappe für EventSource, die nie etwas tut ausser zuzugehen.
class FakeEventSource {
  static CONNECTING = 0;
  static OPEN = 1;
  static CLOSED = 2;

  constructor(url) {
    this.url = url;
    this.readyState = FakeEventSource.CONNECTING;
  }

  close() {
    this.readyState = FakeEventSource.CLOSED;
  }
}

// Antwortet auf den Verlauf mit einer leeren Liste und auf das Senden mit 202.
function fakeFetch(url) {
  if (url.startsWith("/api/messages")) {
    return Promise.resolve({ status: 202 });
  }
  return Promise.resolve({ status: 200, json: async () => [] });
}

let fetchMock;
let randomUuidMock;

beforeEach(() => {
  fetchMock = vi.fn(fakeFetch);
  randomUuidMock = vi.fn(() => FIXED_UUID);
  vi.stubGlobal("EventSource", FakeEventSource);
  vi.stubGlobal("fetch", fetchMock);
  vi.stubGlobal("crypto", { randomUUID: randomUuidMock });
});

afterEach(() => {
  vi.unstubAllGlobals();
});

// Tippt einen Namen in das Namensfeld des Startbildschirms.
function typeName(name) {
  const nameInput = screen.getByLabelText("Dein Name");
  fireEvent.change(nameInput, { target: { value: name } });
}

// Klickt auf einen Knopf mit genau diesem Text.
function clickButton(text) {
  const button = screen.getByRole("button", { name: text });
  fireEvent.click(button);
}

// Tippt eine Nachricht und klickt auf «Senden». Wartet, bis das Feld wieder
// leer ist, also die Antwort 202 da ist.
async function sendMessage(text) {
  const input = screen.getByLabelText("Nachricht");
  fireEvent.change(input, { target: { value: text } });
  clickButton("Senden");
  await waitFor(() => {
    expect(input).toHaveValue("");
  });
}

// Liest die senderId aus allen bisherigen POST /api/messages.
function sentSenderIds() {
  const senderIds = [];
  for (const call of fetchMock.mock.calls) {
    const url = call[0];
    if (url === "/api/messages") {
      const body = JSON.parse(call[1].body);
      senderIds.push(body.senderId);
    }
  }
  return senderIds;
}

describe("App", () => {
  // Ohne Namen kein Raum (Spec 4.1). Leerzeichen zählen nicht als Name.
  test("bei leerem Namen sind beide Raum-Knöpfe gesperrt, danach nicht mehr", () => {
    render(<App />);
    const general = screen.getByRole("button", { name: "Allgemein" });
    const development = screen.getByRole("button", { name: "Entwicklung" });

    expect(general).toBeDisabled();
    expect(development).toBeDisabled();

    typeName("   ");
    expect(general).toBeDisabled();

    typeName("Anna");
    expect(general).toBeEnabled();
    expect(development).toBeEnabled();
  });

  // Nach dem Klick auf einen Raum zeigt die Kopfzeile Raum und eigenen Namen.
  test("nach Klick auf «Allgemein» zeigt der Chat-Bildschirm Raum und Namen", () => {
    render(<App />);
    typeName("Anna");

    clickButton("Allgemein");

    const roomName = screen.getByText("Allgemein");
    const ownName = screen.getByText("Anna");
    const backButton = screen.getByRole("button", { name: "◄ Räume" });
    expect(roomName).toHaveClass("room-name");
    expect(ownName).toHaveClass("own-name");
    expect(backButton).toBeInTheDocument();
  });

  // Zurück zur Raumauswahl: Der Name steht noch im Feld (Spec 4.1).
  test("nach «◄ Räume» steht der Name noch im Feld", () => {
    render(<App />);
    typeName("Anna");
    clickButton("Allgemein");

    clickButton("◄ Räume");

    const nameInput = screen.getByLabelText("Dein Name");
    expect(nameInput).toHaveValue("Anna");
  });

  // Die senderId entsteht genau einmal pro Fenster und bleibt beim
  // Raumwechsel gleich (Spec 5.2). Sonst wären die eigenen Nachrichten nach
  // dem Wechsel plötzlich fremd.
  test("beim Raumwechsel bleibt die senderId dieselbe", async () => {
    render(<App />);
    typeName("Anna");

    clickButton("Entwicklung");
    await sendMessage("in Entwicklung");
    clickButton("◄ Räume");
    clickButton("Allgemein");
    await sendMessage("in Allgemein");

    expect(randomUuidMock).toHaveBeenCalledTimes(1);
    const senderIds = sentSenderIds();
    expect(senderIds).toEqual(["web-" + FIXED_UUID, "web-" + FIXED_UUID]);
  });
});
