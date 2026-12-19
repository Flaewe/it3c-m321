// Die zwei festen Räume des Chats (Spec 3.5).
//
// Sie stehen als Konstante im Code, weil es in dieser Ausbaustufe kein
// Anlegen und kein Löschen von Räumen gibt. Die UUIDs müssen genau so heissen
// wie die roomId, mit der Nachrichten gesendet und gespeichert werden.
export const ROOMS = [
  { id: "9a8b7c6d-2222-4e3f-9a0b-1c2d3e4f5061", name: "Allgemein" },
  { id: "9a8b7c6d-2222-4e3f-9a0b-00000000000b", name: "Entwicklung" },
];
