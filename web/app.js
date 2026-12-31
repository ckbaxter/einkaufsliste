// Weboberfläche zum Eintragen am iPad. Abgehakt und sortiert wird in der Android-App.
//
// Anmeldung: Der Token steckt in einem HttpOnly-Cookie, dieses Skript bekommt ihn nie zu sehen.
// Daten: Kopie des Server-Stands nur im Arbeitsspeicher. /events meldet Änderungen, /sync holt sie ab.
// Ausgabe: Texte kommen ausschließlich über textContent in die Seite, nie als HTML.

import {
  alsoOn, categoryOf, categoryTree, dayKey, emptySnapshot, markParts, matchProducts, merge, missedLabel, nameKey, offerBadge, offerChoices,
  offerFromDates, offerHint, offerSpan, openCount, openItem, parsePrice, priceText, productByName, readEntry, recentlyDone, searchItems, sections,
  splitPrice, storeList, suggestCategory, weekStart, whiteTextOn,
} from "./logic.js";

const POLL_MS = 60_000; // falls eine Verbindung unbemerkt abreißt, z. B. beim VPN
const RETRY_MS = 5_000;
const TIMEOUT_MS = 15_000;
const STALE_MS = 10 * 60_000;
const COLORS = ["#C62828", "#D9480F", "#B08900", "#3D8B40", "#2E7D5B", "#0C8599", "#1565C0", "#3949AB", "#7B1FA2", "#C2255C",
  "#8B4513", "#607D8B"];

const $ = (id) => document.getElementById(id);

let snap = emptySnapshot();
let storeId = load("store");
let also = new Set();
let categoryChosen = false;
let searchMode = "all"; // all, name, note
let shownDay = null; // Tag der Anzeige: Am nächsten wird aus „bis So“ vielleicht „vorbei“
let connection = "connecting"; // connecting, online, offline
let synced = null; // { at: Uhrzeit des Servers, seen: performance.now() }
let undo = null;

// ---------- Hilfen ----------

function load(key) {
  try { return localStorage.getItem(key); } catch { return null; }
}

function save(key, value) {
  try { localStorage.setItem(key, value); } catch { /* Speicher gesperrt: gilt nur bis zum Schließen */ }
}

/** Element bauen. Kinder sind Elemente oder Texte. */
function el(tag, props = {}, ...children) {
  const { data, style, attrs, ...rest } = props;
  const node = Object.assign(document.createElement(tag), rest);
  Object.assign(node.dataset, data);
  for (const [k, v] of Object.entries(style ?? {})) node.style.setProperty(k, v);
  for (const [k, v] of Object.entries(attrs ?? {})) node.setAttribute(k, v);
  node.append(...children);
  return node;
}

/** Inhalt austauschen, ohne dass ein Knopf mit demselben data-key den Tastaturfokus verliert. */
function fill(container, nodes) {
  const key = container.contains(document.activeElement) ? document.activeElement.dataset.key : null;
  container.replaceChildren(...nodes);
  if (key) [...container.querySelectorAll("[data-key]")].find((n) => n.dataset.key === key)?.focus();
}

function icon(path) {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("aria-hidden", "true");
  svg.append(document.createElementNS(ns, "path"));
  svg.firstChild.setAttribute("d", path);
  return svg;
}
const PENCIL = "M4 20h4L19 9l-4-4L4 16v4z";
const CROSS = "M6 6l12 12M18 6L6 18";

// ---------- Server ----------

class ApiError extends Error {
  constructor(status, body) {
    super(body?.message ?? (status ? "Der Server meldet einen Fehler." : "Keine Verbindung zum Server."));
    this.status = status;
    this.code = body?.error;
  }
}

async function api(method, path, body) {
  let response, answer = null;
  const file = body instanceof Blob;
  try {
    response = await fetch(`/api/v1${path}`, {
      method,
      credentials: "same-origin",
      headers: body ? { "Content-Type": file ? body.type : "application/json" } : {},
      body: file ? body : body && JSON.stringify(body),
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    if (response.status !== 204) answer = await response.json().catch(() => null);
  } catch {
    throw new ApiError(0);
  }
  if (!response.ok) {
    if (response.status === 401) showPairing();
    throw new ApiError(response.status, answer);
  }
  return answer;
}

let running = null;
let again = false;

/** Änderungen holen. Kommt während eines Abrufs ein weiterer Wunsch, folgt danach genau ein neuer. */
function sync() {
  again = true;
  running ??= (async () => {
    try {
      while (again) {
        again = false;
        const answer = await api("GET", `/sync?since=${snap.cursor}`);
        if (snap.epoch && answer.epoch !== snap.epoch) { // neue Datenbank auf dem Server
          snap = emptySnapshot();
          again = true;
          continue;
        }
        const changed = snap.epoch === null || answer.cursor !== snap.cursor;
        merge(snap, answer);
        synced = { at: new Date(answer.serverTime), seen: Date.now() };
        connection = "online";
        if (changed) render();
      }
    } catch (error) {
      connection = "offline";
      throw error;
    } finally {
      running = null;
      renderState();
    }
  })();
  return running;
}

let events = null;
let retry = null;

function connect() {
  disconnect();
  if (document.hidden || $("app").hidden) return;
  events = new EventSource("/api/v1/events");
  events.addEventListener("changed", () => sync().catch(() => {}));
  events.addEventListener("error", () => {
    connection = "offline";
    renderState();
    // Bei einer Fehlerantwort gibt der Browser auf. Dann selbst neu versuchen, /sync erkennt ein gesperrtes Gerät.
    if (events?.readyState === EventSource.CLOSED) {
      disconnect();
      retry = setTimeout(() => sync().catch(() => {}).finally(connect), RETRY_MS);
    }
  });
}

function disconnect() {
  clearTimeout(retry);
  events?.close();
  events = null;
}

/** Hat ein neuer Tag begonnen, stimmen Schilder und Auswahl der Angebote nicht mehr. */
function checkDay() {
  if (shownDay && shownDay !== dayKey() && !$("app").hidden) {
    entryOffer.set("");
    render();
  }
}

document.addEventListener("visibilitychange", () => {
  if (document.hidden) return disconnect();
  checkDay();
  connect();
});
window.addEventListener("online", connect);
setInterval(() => {
  checkDay();
  if (!document.hidden && !$("app").hidden) sync().catch(() => {});
  renderState();
}, POLL_MS);

// ---------- Kopplung ----------

function show(id) {
  for (const part of ["start", "pairing", "app"]) $(part).hidden = part !== id;
}

function showPairing() {
  disconnect();
  snap = emptySnapshot();
  synced = null;
  $("search").value = "";
  document.querySelectorAll("dialog[open]").forEach((d) => d.close());
  if (window.isSecureContext) {
    $("pair-install").hidden = navigator.standalone !== false; // false: iPad oder iPhone, aber im Safari-Tab
    show("pairing");
  } else {
    $("start-text").textContent = "Die Einkaufsliste funktioniert nur über eine https-Adresse.";
    show("start");
  }
}

$("pair-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  $("pair-error").textContent = "";
  const code = $("pair-code").value.replace(/\D/g, "");
  const name = $("pair-name").value.trim();
  if (code.length !== 6 || !name) {
    $("pair-error").textContent = "Bitte den sechsstelligen Code und einen Namen eingeben.";
    return;
  }
  try {
    await api("POST", "/session", { code, name });
    $("pair-code").value = "";
    await start();
  } catch (error) {
    $("pair-error").textContent = error.message;
  }
});

async function start() {
  try {
    await api("GET", "/session");
    await sync();
    show("app");
    connect();
  } catch (error) {
    if (error.status === 401) return; // die Kopplung ist schon zu sehen
    show("start");
    $("start-text").textContent = `${error.message} Neuer Versuch …`;
    setTimeout(start, RETRY_MS);
  }
}

// ---------- Anzeige ----------

const currentStore = () => snap.stores.get(storeId);

function render() {
  shownDay = dayKey();
  const stores = storeList(snap);
  if (!currentStore()) storeId = stores[0]?.id ?? null;
  const store = currentStore();
  also = new Set([...also].filter((id) => snap.stores.has(id) && id !== storeId));
  const searching = !!store && !!$("search").value.trim();
  $("app").classList.toggle("searching", searching);
  $("search-box").hidden = !store;
  $("search-clear").hidden = !$("search").value;

  fill($("stores"), stores.map((s) => el("button", {
    type: "button", className: "store", data: { key: s.id }, attrs: s.id === storeId && !searching ? { "aria-current": "true" } : {},
    onclick: () => selectStore(s.id),
  }, storeTile(s), el("span", { className: "store-label" }, s.name),
  el("span", { className: "count" }, `${openCount(snap, s.id)} offen`))));

  $("store-symbol").replaceChildren(...(store && !searching ? [storeTile(store)] : []));
  $("store-name").textContent = searching ? "Suche" : store?.name ?? "Noch kein Laden";
  $("edit-store").hidden = $("entry").hidden = !store || searching;
  $("search-modes").hidden = !searching;
  if (searching) {
    renderSearch();
  } else if (store) {
    renderCategoryOptions($("category"));
    renderEntry();
    renderList(store);
  } else {
    fill($("list"), [el("p", { className: "empty" }, "Lege links den ersten Laden an. Danach kannst du Artikel eintragen.")]);
  }
}

const letterTile = (s) => el("span", {
  className: "tile", ariaHidden: "true", style: { background: s.color, color: whiteTextOn(s.color) ? "#FFFFFF" : "#000000" },
}, ([...s.name][0] ?? "").toUpperCase());

/** Logo auf weißem Grund, damit es auch im dunklen Design zu erkennen ist. Ohne Logo der Anfangsbuchstabe. */
function storeTile(s) {
  if (!s.logo) return letterTile(s);
  const image = el("img", { className: "tile logo", alt: "", src: `/api/v1/stores/${s.id}/logo?v=${s.logo}` });
  image.addEventListener("error", () => image.replaceWith(letterTile(s)), { once: true });
  return image;
}

function selectStore(id) {
  storeId = id;
  save("store", id);
  also.clear();
  entryOffer.set("");
  say("");
  $("search").value = "";
  render();
}

/** Schild hinter dem Namen, z. B. „% bis So“. */
function badge(item) {
  const label = offerBadge(item.offer, item.price);
  return label ? [el("span", { className: "badge", data: { offer: label.state }, role: "img", ariaLabel: label.spoken }, label.text)] : [];
}

/** Auswahl eines Angebots. „Datum“ zeigt darunter zwei Felder, erst mit einem gültigen „Bis“ entsteht daraus ein Wert.
 * Das Preisfeld gibt es nur mit einem Angebot. typed: mit dem Namen eingetippter Preis, er heißt ohne gewählten Zeitraum
 * „diese Woche“. onOwnPrice läuft, sobald hier etwas anderes gilt und er aus dem Namen verschwinden soll.
 */
function offerPicker(id, onOwnPrice = () => {}) {
  const [chips, dates, from, to, hint, priceRow, price] = ["", "-dates", "-from", "-to", "-hint", "-price-row", "-price"].map((part) => $(id + part));
  let chosen = "", dating = false, error = "", typed = null;
  const current = () => chosen || (typed && !dating ? weekStart() : "");

  function setTyped(next) {
    if (typed && !next) price.value = "";
    if (next) price.value = priceText(next);
    typed = next;
  }

  function ownPrice() {
    if (!typed) return;
    chosen = current();
    typed = null;
    onOwnPrice();
  }

  function render() {
    const value = current();
    const chip = (label, on, onclick, plain) => el("button", {
      type: "button", className: `chip toggle${plain ? "" : " offer"}`, ariaPressed: String(on), data: { key: `offer-${label}` }, onclick,
    }, label);
    fill(chips, [...offerChoices().map(([v, label]) => chip(label, !dating && v === value, () => pick(v), !v)),
      chip("Datum", dating, () => { if (!dating) pick("", true); })]);
    dates.hidden = !dating;
    hint.textContent = error || offerHint(value);
    priceRow.hidden = !value;
  }

  /** Zeitraum antippen. Der Preis bleibt, nur „Kein Angebot“ nimmt ihn mit. */
  function pick(next, open = false) {
    if (!next && !open) {
      ownPrice();
      price.value = "";
    }
    set(next, price.value, open);
  }

  function set(next, cost = "", open = false) {
    const span = offerSpan(next);
    chosen = next;
    price.value = cost;
    dating = open || !!span?.custom;
    from.value = dating && span ? span.from : "";
    to.value = dating && span ? span.to : "";
    error = dating && !span ? offerFromDates("", "").error : "";
    render();
  }

  for (const input of [from, to]) {
    input.addEventListener("input", () => {
      const result = offerFromDates(from.value, to.value);
      chosen = result.offer ?? "";
      error = result.error ?? "";
      if (!error && $("message").classList.contains("error")) say(""); // die Meldung zum fehlenden Datum ist erledigt
      render();
    });
  }
  price.addEventListener("input", () => {
    ownPrice();
    render();
  });
  return {
    set, render, setTyped,
    get value() { return current(); },
    get price() { return current() ? parsePrice(price.value) ?? "" : ""; },
    get error() {
      return error || (current() && price.value.trim() && !parsePrice(price.value) ? "Den Preis bitte so eingeben: 1,49" : "");
    },
  };
}

const entryOffer = offerPicker("offer", () => { [$("name").value] = splitPrice($("name").value); }); // gilt nur für den nächsten Artikel in diesem Laden
const itemOffer = offerPicker("item-offer");

function renderList(store) {
  const groups = sections(snap, store);
  fill($("list"), groups.length ? groups.map(({ category, rows }) => el("section", { className: "card group" },
    el("h2", {}, el("span", { className: "symbol", ariaHidden: "true", style: { "--color": category.color } }, category.icon), category.name),
    ...rows.map(({ item, product, category: own }) => {
      const others = alsoOn(snap, item);
      const details = [item.quantity, missedLabel(item.missed), own.parentId && `${own.icon} ${own.name}`, item.note, others.length && `auch auf ${others.join(", ")}`];
      return el("div", { className: "row" },
        el("div", { className: "text" }, el("span", {}, el("span", {}, product.name), ...badge(item)), el("small", {}, details.filter(Boolean).join(" · "))),
        el("button", { type: "button", className: "round", ariaLabel: `${product.name} ändern`, data: { key: `edit-${item.id}` },
          onclick: () => editItem(item.id) }, icon(PENCIL)),
        el("button", { type: "button", className: "round", ariaLabel: `${product.name} von der Liste nehmen`, data: { key: `remove-${item.id}` },
          onclick: () => removeItem(item.id) }, icon(CROSS)));
    }))) : [el("p", { className: "empty" }, "Auf dieser Liste steht nichts.")]);
}

// ---------- Suche ----------

const SEARCH_MODES = [["all", "Alle", () => true], ["name", "Artikel", (hit) => hit.inName], ["note", "Notizen", (hit) => hit.inNote]];

const marked = (text) => markParts(text, $("search").value).map(([part, hit]) => (hit ? el("mark", {}, part) : part));

/** Treffer aus allen Läden statt der Liste. Sucht im Stand auf diesem Gerät, der Server wird nicht gefragt. */
function renderSearch() {
  const hits = searchItems(snap, $("search").value);
  fill($("search-modes"), SEARCH_MODES.map(([mode, label, test]) => el("button", {
    type: "button", className: "chip toggle", ariaPressed: String(mode === searchMode), data: { key: `mode-${mode}` },
    onclick: () => {
      searchMode = mode;
      render();
    },
  }, `${label} · ${hits.filter(test).length}`)));

  const shown = hits.filter(SEARCH_MODES.find(([mode]) => mode === searchMode)[2]);
  const groups = storeList(snap).map((store) => [store, shown.filter((hit) => hit.store === store)]).filter(([, rows]) => rows.length);
  fill($("list"), groups.length ? groups.map(([store, rows]) => el("section", { className: "card group" },
    el("h2", {}, storeTile(store), store.name),
    ...rows.map((hit) => el("button", { type: "button", className: "row hit", data: { key: `hit-${hit.item.id}` }, onclick: () => openHit(hit) },
      el("span", { className: "text" },
        el("span", {}, el("span", {}, ...marked(hit.product.name)), ...(hit.item.done ? [] : badge(hit.item))),
        el("small", {}, ...[!hit.item.done && hit.item.quantity && [hit.item.quantity], hit.item.note && ["Notiz: ", ...marked(hit.item.note)]]
          .filter(Boolean).flatMap((part, i) => (i ? [" · ", ...part] : part)))),
      ...(hit.item.done ? [el("span", { className: "done" }, "abgehakt")] : []))),
  )) : [el("p", { className: "empty", role: "status" }, "Nichts gefunden.")]);
}

/** Öffnet den Laden eines Treffers. Offenes wird dort gezeigt, Abgehaktes steht zum Eintragen bereit. */
function openHit({ store, item, product }) {
  selectStore(store.id);
  if (item.done) {
    $("name").value = product.name;
    categoryChosen = false;
    renderEntry();
    window.scrollTo(0, 0);
    $("entry").querySelector("button.primary").focus();
    return;
  }
  const button = [...$("list").querySelectorAll("[data-key]")].find((n) => n.dataset.key === `edit-${item.id}`);
  const row = button?.closest(".row");
  row?.classList.add("found");
  row?.scrollIntoView({ block: "center" });
  button?.focus({ preventScroll: true });
}

function endSearch() {
  $("search").value = "";
  searchMode = "all";
  render();
}

$("search-clear").append(icon(CROSS));
$("search-clear").addEventListener("click", endSearch);
$("search").addEventListener("input", render);
$("search").addEventListener("keydown", (event) => {
  if (event.key === "Enter") $("search").blur(); // Tastatur schließen, die Treffer bleiben
  if (event.key === "Escape") {
    event.preventDefault();
    endSearch();
  }
});

// ---------- Eintragen: Anzeige ----------

function renderCategoryOptions(select) {
  const value = select.value;
  select.replaceChildren(...categoryTree(snap).map((c) =>
    el("option", { value: c.id }, `${c.parentId ? "\u2003" : ""}${c.icon} ${c.name}`)));
  select.value = value;
}

/** Vorschlag, „Auch auf“ und Schnellauswahl zum aktuellen Text im Eingabefeld. */
function renderEntry() {
  const { name, price } = readEntry(snap, $("name").value);
  const known = name && productByName(snap, name);
  if (!categoryChosen || !$("category").value) {
    const suggested = known ? categoryOf(snap, known) : suggestCategory(name, snap.categories.values());
    $("category").value = (suggested ?? [...snap.categories.values()].find((c) => c.fallback)).id;
    $("category-label").textContent = suggested && !known ? "Kategorie (Vorschlag)" : "Kategorie";
  } else {
    $("category-label").textContent = "Kategorie";
  }

  entryOffer.setTyped(price);
  entryOffer.render();

  const others = storeList(snap).filter((s) => s.id !== storeId);
  $("also-row").hidden = !others.length;
  fill($("also"), others.map((s) => el("button", {
    type: "button", className: "chip toggle", ariaPressed: String(also.has(s.id)), data: { key: s.id },
    onclick: () => {
      if (!also.delete(s.id)) also.add(s.id);
      renderEntry();
    },
  }, s.name)));

  const quick = name ? matchProducts(snap, name) : recentlyDone(snap, storeId);
  $("quick-row").hidden = !quick.length;
  $("quick-label").textContent = name ? "Bekannte Artikel" : "Zuletzt abgehakt";
  fill($("quick"), quick.map((p) => {
    const chip = el("button", { type: "button", className: "chip", data: { key: p.id } }, `+ ${p.name}`);
    const tap = () => add(p.name);
    const done = !name && [...snap.items.values()].find((i) => i.storeId === storeId && i.productId === p.id && i.done);
    if (done) swipeable(chip, tap, () => removeItem(done.id, { undo: false }));
    else chip.onclick = tap;
    return chip;
  }));
}

const SWIPE_PX = 60;

/** Antippen wie gewohnt, nach links wischen entfernt. Ein angefangener Wisch zählt nicht als Antippen. */
function swipeable(node, onTap, onSwipe) {
  let start = null, moved = 0, swiped = false;
  const reset = () => {
    start = null;
    node.style.transform = "";
    node.classList.remove("removing");
  };
  node.classList.add("swipe");
  node.onclick = () => {
    if (!swiped) onTap();
    swiped = false;
  };
  node.addEventListener("pointerdown", (event) => {
    start = { x: event.clientX, id: event.pointerId };
    moved = 0;
    swiped = false;
  });
  node.addEventListener("pointermove", (event) => {
    if (event.pointerId !== start?.id) return;
    moved = Math.min(0, event.clientX - start.x);
    if (!swiped && moved > -10) return;
    swiped = true;
    node.setPointerCapture(event.pointerId); // auch außerhalb des Knopfs weiter folgen
    node.style.transform = `translateX(${moved}px)`;
    node.classList.toggle("removing", moved <= -SWIPE_PX);
  });
  node.addEventListener("pointerup", (event) => {
    if (event.pointerId !== start?.id) return;
    reset();
    if (moved <= -SWIPE_PX) onSwipe();
  });
  node.addEventListener("pointercancel", reset); // z. B. wenn stattdessen die Seite scrollt
}

const CLOCK = new Intl.DateTimeFormat("de-DE", { hour: "2-digit", minute: "2-digit" });
const DAY_CLOCK = new Intl.DateTimeFormat("de-DE", { day: "2-digit", month: "2-digit", hour: "2-digit", minute: "2-digit" });

function renderState() {
  if (!synced) return;
  const stale = Date.now() - synced.seen > STALE_MS;
  const sameDay = Date.now() - synced.seen < 12 * 3600_000;
  $("state").dataset.state = connection === "offline" ? "offline" : stale ? "stale" : "online";
  $("state").textContent = [connection === "offline" ? "● offline" : "● synchron",
    `Stand ${(sameDay ? CLOCK : DAY_CLOCK).format(synced.at)}`, stale && "evtl. veraltet"].filter(Boolean).join(" · ");
}

function say(text, { error = false, onUndo = null } = {}) {
  $("message").textContent = text;
  $("message").classList.toggle("error", error);
  undo = onUndo;
  $("undo").hidden = !onUndo;
}

// ---------- Eintragen, ändern, löschen ----------

let busy = false;

/** Nach einer gespeicherten Änderung den neuen Stand holen. Klappt nur das nicht, ist trotzdem gespeichert. */
const refresh = () => sync().catch(() => {});

async function add(chosen = null) {
  if (busy) return;
  const typed = $("name").value;
  const entry = readEntry(snap, typed); // „2 Pap“ und dann „Paprika“ antippen behält die 2
  if (chosen) entry.name = chosen;
  const field = $("quantity").value;
  const quantity = field.trim() || entry.quantity;
  if (!entry.name) {
    say("Bitte zuerst einen Artikel eintippen.", { error: true });
    return;
  }
  if (quantity && quantity.length > 20) {
    say("Die Menge darf höchstens 20 Zeichen haben.", { error: true });
    return;
  }
  if (entryOffer.error) {
    say(entryOffer.error, { error: true });
    return;
  }
  busy = true;
  const wanted = entryOffer.value, price = entryOffer.price;
  const home = storeId; // das Angebot gilt nur hier, nicht für „Auch auf“
  let here = false;
  const added = [], present = [];
  try {
    for (const id of [home, ...also]) {
      const store = snap.stores.get(id);
      if (!store) continue;
      const before = openItem(snap, id, entry.name);
      if (id === home) here = !!before;
      await api("POST", "/items", { storeId: id, name: entry.name, quantity, offer: id === home && wanted ? wanted : null,
        price: id === home && price ? price : null, categoryId: categoryChosen ? $("category").value : null });
      (before ? present : added).push(store.name);
    }
    // Wer währenddessen schon weitertippt, behält seinen Text
    if ($("name").value === typed) {
      $("name").value = "";
      categoryChosen = false;
    }
    if ($("quantity").value === field) $("quantity").value = "";
    also.clear();
    entryOffer.set("");
    const kept = [quantity && "Menge", wanted && here && "Angebot"].filter(Boolean).join(" und ");
    say([added.length && `${entry.name} eingetragen: ${added.join(", ")}.`,
      present.length && `${entry.name} steht schon auf: ${present.join(", ")}.${kept ? ` ${kept} übernommen.` : ""}`].filter(Boolean).join(" "));
  } catch (error) {
    say(`Nicht gespeichert. ${error.message}${added.length ? ` Schon eingetragen: ${added.join(", ")}.` : ""}`, { error: true });
  } finally {
    busy = false;
  }
  await refresh();
  if (!$("app").hidden && currentStore()) renderEntry();
}

async function removeItem(id, { undo: undoable = true } = {}) {
  const item = snap.items.get(id);
  const store = currentStore();
  if (!item || !store) return;
  const { name } = snap.products.get(item.productId);
  try {
    await api("DELETE", `/items/${id}?version=${item.version}`);
    say(item.done ? `${name} aus „Zuletzt abgehakt“ entfernt.` : `${name} von ${store.name} genommen.`, {
      onUndo: undoable ? async () => {
        say("");
        try {
          await api("POST", "/items", { storeId: store.id, name, quantity: item.quantity, note: item.note, offer: item.offer, price: item.price });
        } catch (error) {
          say(`Nicht zurückgeholt. ${error.message}`, { error: true });
        }
        await refresh();
      } : null,
    });
  } catch (error) {
    if (error.status !== 404) {
      say(error.status === 409 ? `${name} wurde gerade auf einem anderen Gerät geändert. Bitte noch einmal.` : `Nicht gelöscht. ${error.message}`,
        { error: true });
    }
  }
  await refresh();
}

$("entry").addEventListener("submit", (event) => {
  event.preventDefault();
  $("name").focus();
  add();
});
$("name").addEventListener("input", () => {
  if (!$("name").value.trim()) categoryChosen = false;
  if ($("name").value) say("");
  renderEntry();
});
$("category").addEventListener("change", () => {
  categoryChosen = true;
  renderEntry();
});
$("undo").addEventListener("click", () => undo?.());

// ---------- Dialoge ----------

const errorIn = (dialog, text) => { dialog.querySelector(".error").textContent = text; };

function openDialog(dialog) {
  errorIn(dialog, "");
  dialog.showModal();
}

/** Formular eines Dialogs: speichert, schließt danach und zeigt Fehler im Dialog. */
function onSave(dialog, action) {
  dialog.querySelector("form").addEventListener("submit", async (event) => {
    event.preventDefault();
    errorIn(dialog, "");
    const button = dialog.querySelector("button.primary");
    button.disabled = true;
    try {
      await action();
      dialog.close();
      await refresh();
    } catch (error) {
      if (error.status === 409) await refresh();
      errorIn(dialog, error.status === 409
        ? "Inzwischen auf einem anderen Gerät geändert. Noch einmal speichern übernimmt deine Eingaben." : error.message);
    } finally {
      button.disabled = false;
    }
  });
}
document.querySelectorAll("[data-close]").forEach((b) => b.addEventListener("click", () => b.closest("dialog").close()));

let editing = null; // Stand beim Öffnen: gesendet wird nur, was sich geändert hat

function editItem(id) {
  const item = snap.items.get(id);
  if (!item) return;
  const product = snap.products.get(item.productId);
  editing = { id, name: product.name, quantity: item.quantity ?? "", note: item.note ?? "", offer: item.offer ?? "", price: item.price ?? "",
    categoryId: categoryOf(snap, product).id };
  itemOffer.set(editing.offer, priceText(editing.price));
  renderCategoryOptions($("item-category"));
  $("item-name").value = editing.name;
  $("item-quantity").value = editing.quantity;
  $("item-note").value = editing.note;
  $("item-category").value = editing.categoryId;
  openDialog($("item-dialog"));
}

onSave($("item-dialog"), async () => {
  const now = { name: $("item-name").value.trim(), quantity: $("item-quantity").value.trim(), note: $("item-note").value.trim(), offer: itemOffer.value, price: itemOffer.price,
    categoryId: $("item-category").value };
  if (!nameKey(now.name)) throw new Error("Der Artikel braucht einen Namen.");
  if (itemOffer.error) throw new Error(itemOffer.error);
  const changes = Object.fromEntries(Object.entries(now).filter(([k, v]) => v !== editing[k]));
  const item = snap.items.get(editing.id);
  if (!item) throw new Error("Der Artikel steht nicht mehr auf der Liste.");
  if (Object.keys(changes).length) await api("PATCH", `/items/${item.id}`, { version: item.version, ...changes });
  say("");
});

let storeForm = null; // ID des Ladens oder null für einen neuen
let logoFile = null; // gewähltes eigenes Bild, schon verkleinert
let logoRemoved = false;

const LOGO_PIXELS = 192;
const LOGO_BYTES = 60 * 1024; // der Server nimmt höchstens 64 KB je Anfrage

/** Verkleinert ein Bild. PNG behält durchsichtige Stellen, für Fotos ist es zu groß, dann wird es ein JPEG auf Weiß. */
async function shrink(file) {
  const image = await createImageBitmap(file);
  const scale = Math.min(1, LOGO_PIXELS / Math.max(image.width, image.height));
  const canvas = el("canvas", { width: Math.max(1, Math.round(image.width * scale)), height: Math.max(1, Math.round(image.height * scale)) });
  const context = canvas.getContext("2d");
  const blob = (type) => new Promise((resolve) => canvas.toBlob(resolve, type, 0.9));
  context.drawImage(image, 0, 0, canvas.width, canvas.height);
  const png = await blob("image/png");
  if (png.size <= LOGO_BYTES) return { canvas, blob: png };
  context.globalCompositeOperation = "destination-over";
  context.fillStyle = "#FFFFFF";
  context.fillRect(0, 0, canvas.width, canvas.height);
  return { canvas, blob: await blob("image/jpeg") };
}

function renderLogo() {
  const store = snap.stores.get(storeForm);
  const shown = { ...store, name: $("store-input").value.trim(), color: document.querySelector("input[name=color]:checked").value,
    logo: logoRemoved ? null : store?.logo };
  if (logoFile) logoFile.canvas.className = "tile logo";
  $("logo-preview").replaceChildren(logoFile?.canvas ?? storeTile(shown));
  $("logo-remove").hidden = !logoFile && !shown.logo;
}

$("logo-pick").addEventListener("click", () => $("logo-file").click());
$("logo-file").addEventListener("change", async () => {
  const [file] = $("logo-file").files;
  $("logo-file").value = ""; // dasselbe Bild lässt sich danach noch einmal wählen
  if (!file) return;
  errorIn($("store-dialog"), "");
  try {
    logoFile = await shrink(file);
    logoRemoved = false;
    $("store-website").value = "";
    renderLogo();
  } catch {
    errorIn($("store-dialog"), "Dieses Bild lässt sich nicht öffnen.");
  }
});
$("logo-remove").addEventListener("click", () => {
  logoFile = null;
  logoRemoved = true;
  $("store-website").value = "";
  renderLogo();
});
$("store-input").addEventListener("input", renderLogo);
$("colors").addEventListener("change", renderLogo);
$("store-website").addEventListener("input", () => {
  if (!logoFile) return;
  logoFile = null; // die Webseite ersetzt das gewählte Bild
  renderLogo();
});

/** Logo zum gerade gespeicherten Laden. Klappt das nicht, bleibt der Laden trotzdem gespeichert. */
async function saveLogo(store) {
  const website = $("store-website").value.trim();
  const path = `/stores/${store.id}/logo`;
  if (logoFile) await api("PUT", path, logoFile.blob);
  else if (website && (logoRemoved || !store.logo || website !== store.website)) await api("POST", path, { website });
  else if (store.logo && (logoRemoved || (store.website && !website))) await api("DELETE", path);
}

function openStoreDialog(id) {
  storeForm = id;
  const store = snap.stores.get(id);
  const color = store?.color ?? COLORS[(snap.stores.size * 5) % COLORS.length];
  $("store-title").textContent = store ? "Laden ändern" : "Neuer Laden";
  $("store-input").value = store?.name ?? "";
  const colors = COLORS.includes(color) ? COLORS : [color, ...COLORS];
  $("colors").replaceChildren(...colors.map((c, i) => el("label", { style: { "--color": c } },
    el("input", { type: "radio", name: "color", value: c, checked: c === color, ariaLabel: `Farbe ${i + 1}` }))));
  $("store-website").value = store?.website ?? "";
  logoFile = null;
  logoRemoved = false;
  renderLogo();
  openDialog($("store-dialog"));
}

onSave($("store-dialog"), async () => {
  const name = $("store-input").value.trim();
  if (!name) throw new Error("Der Laden braucht einen Namen.");
  const color = document.querySelector("input[name=color]:checked").value;
  let saved;
  if (storeForm) {
    const store = snap.stores.get(storeForm);
    if (!store) throw new Error("Den Laden gibt es nicht mehr.");
    saved = await api("PATCH", `/stores/${store.id}`, { version: store.version, name, color });
  } else {
    saved = await api("POST", "/stores", { name, color, sortOrder: snap.stores.size });
    storeId = saved.id;
    save("store", storeId);
    $("search").value = "";
  }
  try {
    await saveLogo(saved);
  } catch (error) {
    say(`Der Laden ist gespeichert, das Logo nicht. ${error.message}`, { error: true });
  }
});
$("new-store").addEventListener("click", () => openStoreDialog(null));
$("edit-store").addEventListener("click", () => openStoreDialog(storeId));

const settings = $("settings-dialog");

$("open-settings").addEventListener("click", () => {
  $("code").textContent = "";
  $("devices").replaceChildren();
  settings.querySelector(`input[value=${document.documentElement.dataset.theme ?? "auto"}]`).checked = true;
  openDialog(settings);
  renderDevices();
  renderVersion();
});
settings.querySelector("form").addEventListener("submit", (event) => event.preventDefault());
settings.querySelectorAll("input[name=theme]").forEach((input) => input.addEventListener("change", () => {
  save("theme", input.value);
  if (input.value === "auto") delete document.documentElement.dataset.theme;
  else document.documentElement.dataset.theme = input.value;
}));

/** Version des Servers, mit dem auch diese Weboberfläche ausgeliefert wird. */
async function renderVersion() {
  try {
    const { version } = await api("GET", "/health");
    $("version").textContent = `Version ${version}`;
  } catch {
    $("version").textContent = ""; // dass der Server fehlt, meldet schon die Geräteliste
  }
}

async function renderDevices() {
  try {
    const devices = await api("GET", "/devices");
    $("devices").replaceChildren(...devices.map((d) => el("div", { className: "row" },
      el("div", { className: "text" }, el("span", {}, d.name),
        el("small", {}, d.current ? "dieses Gerät" : d.lastSeenAt ? `zuletzt aktiv ${DAY_CLOCK.format(new Date(d.lastSeenAt))}` : "noch nie aktiv")),
      el("button", { type: "button", className: "secondary", onclick: () => revoke(d) }, "Abmelden"))));
  } catch (error) {
    errorIn(settings, error.message);
  }
}

async function revoke(device) {
  const question = device.current ? "Dieses Gerät abmelden? Zum Eintragen musst du es danach neu koppeln."
    : `„${device.name}“ abmelden? Der Zugang ist sofort gesperrt.`;
  if (!window.confirm(question)) return;
  try {
    await api("DELETE", `/devices/${device.current ? "me" : device.id}`);
    if (device.current) showPairing();
    else await renderDevices();
  } catch (error) {
    errorIn(settings, error.message);
  }
}

$("new-code").addEventListener("click", async () => {
  try {
    const { code } = await api("POST", "/devices/codes");
    $("code").textContent = `Code ${code.slice(0, 3)} ${code.slice(3)}, gültig 5 Minuten`;
  } catch (error) {
    errorIn(settings, error.message);
  }
});

start();
