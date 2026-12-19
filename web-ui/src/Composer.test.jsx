import { fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, test, vi } from "vitest";
import Composer from "./Composer.jsx";

// Prüft das Senden und die Fehlertexte (Spec 3.2, 5.8, 5.9).
//
// fetch wird durch eine Attrappe ersetzt. So lässt sich jeder Status und
// sogar ein Netzwerkfehler nachstellen, ohne Gateway und ohne chat-service.

const ROOM_ID = "9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061";
const SENDER_ID = "web-ich";
const SENDER_NAME = "Flavio";

// Ersetzt fetch durch eine Attrappe, die mit diesem Status antwortet.
function stubFetchWithStatus(status) {
  const fakeFetch = vi.fn().mockResolvedValue({ status });
  vi.stubGlobal("fetch", fakeFetch);
  return fakeFetch;
}

// Zeigt das Eingabefeld und tippt einen Text hinein.
function renderComposerWithText(text) {
  render(<Composer roomId={ROOM_ID} senderId={SENDER_ID} senderName={SENDER_NAME} />);
  const input = screen.getByLabelText("Nachricht");
  fireEvent.change(input, { target: { value: text } });
  const button = screen.getByRole("button", { name: "Senden" });
  return { input, button };
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("Composer", () => {
  // Der Normalfall: 202, das Feld wird leer, und fetch bekam genau die vier
  // Felder aus Spec 3.2.
  test("202 leert das Feld und schickt die vier Felder", async () => {
    const fakeFetch = stubFetchWithStatus(202);
    const { input, button } = renderComposerWithText("Hallo Welt");

    fireEvent.click(button);

    await vi.waitFor(() => {
      expect(input).toHaveValue("");
    });
    const errorText = screen.queryByText(/Nachricht nicht gesendet/);
    expect(errorText).toBeNull();

    const [url, options] = fakeFetch.mock.calls[0];
    const sentBody = JSON.parse(options.body);
    expect(url).toBe("/api/messages");
    expect(options.method).toBe("POST");
    expect(options.headers["Content-Type"]).toBe("application/json");
    expect(sentBody).toEqual({
      roomId: ROOM_ID,
      senderId: SENDER_ID,
      senderName: SENDER_NAME,
      content: "Hallo Welt",
    });
  });

  // Jeder Fehler-Status hat seinen eigenen Text. Der Text bleibt im Feld, und
  // «Senden» ist danach wieder verfügbar (S7).
  const errorCases = [
    { status: 400, text: "Nachricht darf nicht leer sein." },
    { status: 502, text: "Nachricht nicht gesendet: der Chat-Dienst ist nicht erreichbar." },
    { status: 503, text: "Nachricht nicht gesendet: der Broker ist nicht erreichbar." },
    { status: 500, text: "Nachricht nicht gesendet: unbekannter Fehler." },
  ];
  for (const errorCase of errorCases) {
    test("Status " + errorCase.status + " zeigt den richtigen Text, der Text bleibt", async () => {
      stubFetchWithStatus(errorCase.status);
      const { input, button } = renderComposerWithText("bleib stehen");

      fireEvent.click(button);

      const shownError = await screen.findByText(errorCase.text);
      expect(shownError).toHaveClass("send-error");
      expect(input).toHaveValue("bleib stehen");
      expect(button).toBeEnabled();
    });
  }

  // Wirft fetch, kam gar keine Antwort, zum Beispiel weil das Gateway weg ist.
  test("ein Netzwerkfehler zeigt «Verbindung zum Server nicht möglich.»", async () => {
    const fakeFetch = vi.fn().mockRejectedValue(new TypeError("Failed to fetch"));
    vi.stubGlobal("fetch", fakeFetch);
    const { input, button } = renderComposerWithText("bleib stehen");

    fireEvent.click(button);

    const shownError = await screen.findByText("Verbindung zum Server nicht möglich.");
    expect(shownError).toBeInTheDocument();
    expect(input).toHaveValue("bleib stehen");
    // Ohne finally bliebe der Knopf hier für immer gesperrt.
    expect(button).toBeEnabled();
  });

  // Leer oder nur Leerzeichen: Der Knopf ist gesperrt, und es wird nichts
  // gesendet (Spec 5.9).
  test("bei leerem Feld oder nur Leerzeichen ist «Senden» gesperrt", () => {
    const fakeFetch = stubFetchWithStatus(202);
    const { input, button } = renderComposerWithText("");

    expect(button).toBeDisabled();
    fireEvent.change(input, { target: { value: "   " } });
    expect(button).toBeDisabled();
    fireEvent.click(button);

    expect(fakeFetch).not.toHaveBeenCalled();
  });

  // Das Formular lässt sich auch ohne Knopf abschicken, zum Beispiel per Code
  // mit requestSubmit(). Auch dann darf bei Leerzeichen nichts gesendet werden.
  // Das prüft handleSubmit selbst, nicht der gesperrte Knopf.
  test("auch ein Abschicken ohne Knopf sendet bei Leerzeichen nichts", () => {
    const fakeFetch = stubFetchWithStatus(202);
    const { input } = renderComposerWithText("   ");
    const form = input.closest("form");

    fireEvent.submit(form);

    expect(fakeFetch).not.toHaveBeenCalled();
  });

  // Solange der Request läuft, ist der Knopf gesperrt. So kann niemand
  // dieselbe Nachricht zweimal abschicken (Spec 5.8).
  test("solange fetch nicht geantwortet hat, ist «Senden» gesperrt", async () => {
    let answer;
    const pendingResponse = new Promise((resolve) => {
      answer = resolve;
    });
    const fakeFetch = vi.fn().mockReturnValue(pendingResponse);
    vi.stubGlobal("fetch", fakeFetch);
    const { input, button } = renderComposerWithText("einmal");

    fireEvent.click(button);

    await vi.waitFor(() => {
      expect(button).toBeDisabled();
    });
    fireEvent.click(button);
    expect(fakeFetch).toHaveBeenCalledTimes(1);

    answer({ status: 202 });
    await vi.waitFor(() => {
      expect(input).toHaveValue("");
    });
  });
});
