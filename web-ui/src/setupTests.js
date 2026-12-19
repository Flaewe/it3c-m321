// Läuft vor jeder Testdatei.
//
// Die Zeitzone wird fest auf die Schweiz gesetzt. Der Test-Container läuft
// sonst in UTC, und der Test für die Uhrzeit sähe «09:15» statt «10:15»
// (Spec 5.5). So braucht kein Testbefehl ein «-e TZ».
process.env.TZ = "Europe/Zurich";

// Ergänzt expect um Prüfungen für Elemente, zum Beispiel toBeDisabled()
// oder toBeInTheDocument().
import "@testing-library/jest-dom/vitest";

// Entfernt nach jedem Test, was render() gezeichnet hat. React Testing
// Library macht das nur von selbst, wenn Vitest mit «globals» läuft. Ohne
// diese Zeilen lägen die Nachrichten aller Tests gleichzeitig im Dokument,
// und getByText fände plötzlich mehrere.
import { cleanup } from "@testing-library/react";
import { afterEach } from "vitest";

afterEach(() => {
  cleanup();
});
