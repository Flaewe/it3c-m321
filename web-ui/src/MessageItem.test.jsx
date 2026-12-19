import { render, screen } from "@testing-library/react";
import { describe, expect, test } from "vitest";
import MessageItem from "./MessageItem.jsx";

// Prüft die Anzeige einer einzelnen Nachricht (Spec 4.2, 5.5, 5.9), ohne
// Stream und ohne Server.

const OWN_SENDER_ID = "web-ich";

// Baut eine Nachricht wie aus dem Vertrag (Spec 3.4).
function message(senderId, senderName, content) {
  return {
    id: "0b3c2f5a-1111-4a2b-8c3d-4e5f60718293",
    roomId: "9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061",
    senderId,
    senderName,
    content,
    sentAt: "2026-12-18T09:15:30.123456Z",
  };
}

describe("MessageItem", () => {
  // Pflichttest aus Teil D: Fremder Text darf nie als HTML ausgeführt werden.
  // Entstünde ein <img>, würde onerror im Browser einen Alert auslösen (S6).
  test("fremder Text erscheint als Text", () => {
    const attack = "<img src=x onerror=alert(1)>";
    const foreignMessage = message("web-anna", "Anna", attack);

    const { container } = render(<MessageItem message={foreignMessage} ownSenderId={OWN_SENDER_ID} />);

    // Zuerst die Prüfung auf <img>: Würde der Text als HTML gelesen, schlägt
    // der Test genau hier fehl und sagt damit, was schiefging.
    const image = container.querySelector("img");
    expect(image).toBeNull();
    const shownText = screen.getByText(attack);
    expect(shownText).toBeInTheDocument();
  });

  // Über einer eigenen Nachricht steht «Du» und nicht der eigene Name.
  test("eine eigene Nachricht zeigt «Du» und nicht den Namen", () => {
    const ownMessage = message(OWN_SENDER_ID, "Flavio", "Hallo zurück");

    render(<MessageItem message={ownMessage} ownSenderId={OWN_SENDER_ID} />);

    const header = screen.getByText("Du · 10:15");
    const ownName = screen.queryByText(/Flavio/);
    expect(header).toBeInTheDocument();
    expect(ownName).toBeNull();
  });

  // Über einer fremden Nachricht steht der Name des Absenders.
  test("eine fremde Nachricht zeigt den senderName", () => {
    const foreignMessage = message("web-anna", "Anna", "Hallo Welt");

    render(<MessageItem message={foreignMessage} ownSenderId={OWN_SENDER_ID} />);

    const header = screen.getByText("Anna · 10:15");
    expect(header).toBeInTheDocument();
  });

  // sentAt kommt in UTC. Angezeigt wird die Schweizer Zeit, im Dezember also
  // eine Stunde später. Der Test läuft ohne «-e TZ» und prüft damit auch, dass
  // die Setup-Datei die Zeitzone setzt.
  test("sentAt 09:15:30.123456Z wird als 10:15 angezeigt", () => {
    const foreignMessage = message("web-anna", "Anna", "Zeit");

    render(<MessageItem message={foreignMessage} ownSenderId={OWN_SENDER_ID} />);

    const swissTime = screen.getByText(/10:15/);
    const utcTime = screen.queryByText(/09:15/);
    expect(swissTime).toBeInTheDocument();
    expect(utcTime).toBeNull();
  });
});
