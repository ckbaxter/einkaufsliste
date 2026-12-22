// Läuft vor dem ersten Zeichnen, damit das gewählte Design nicht nachträglich umspringt.
(() => {
  let theme = null;
  try { theme = localStorage.getItem("theme"); } catch { /* Speicher gesperrt: Design folgt dem System */ }
  if (theme === "light" || theme === "dark") document.documentElement.dataset.theme = theme;
})();
