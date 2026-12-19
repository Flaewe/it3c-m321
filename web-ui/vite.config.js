import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// Vite baut die Seite für das Dockerfile des Gateways (npm run build) und
// führt die Tests mit Vitest aus (npx vitest run).
//
// Die Tests laufen in jsdom, einem nachgebauten Browser in Node. So gibt es
// document und Elemente, ohne dass ein echter Browser starten muss. Die
// Setup-Datei läuft vor jeder Testdatei.
export default defineConfig({
  plugins: [react()],
  test: {
    environment: "jsdom",
    setupFiles: ["./src/setupTests.js"],
  },
});
