import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import App from "./App.jsx";

// Hängt die Anwendung in die Seite ein. Mehr passiert hier nicht, die ganze
// Arbeit steckt in App.jsx.
//
// StrictMode prüft nur während der Entwicklung zusätzlich. Im fertigen Build
// aus dem Dockerfile hat es keine Wirkung.
const rootElement = document.getElementById("root");
const root = createRoot(rootElement);
root.render(
  <StrictMode>
    <App />
  </StrictMode>,
);
