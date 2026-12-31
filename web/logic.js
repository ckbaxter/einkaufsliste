// Reine Rechenregeln ohne Oberfläche. Namen und Vorschläge rechnen wie app/einkaufsliste/names.py und die
// Android-App (domain/Names.kt, domain/Lists.kt). Geprüft mit tests/suggestion_cases.json in tests/web/test_web.py.

const MIN_PART_LENGTH = 4;

export const cleanName = (name) => name.normalize("NFC").trim().replace(/\s+/g, " ");

/** Schlüssel für „derselbe Artikel“: ohne Groß-/Kleinschreibung und doppelte Leerzeichen. */
export const nameKey = (name) => cleanName(name).toLowerCase();

const by = (...keys) => (a, b) => {
  for (const key of keys) {
    const x = key(a), y = key(b);
    if (x < y) return -1;
    if (x > y) return 1;
  }
  return 0;
};

/** Ganzes Wort vor Wortende vor Wortanfang, danach das längere Stichwort: Apfelsaft ist ein Saft, kein Apfel. */
function score(key, words, keyword) {
  let kind = 0;
  if (key === keyword || words.includes(keyword)) kind = 3;
  else if (keyword.length >= MIN_PART_LENGTH) {
    if (words.some((w) => w.endsWith(keyword))) kind = 2;
    else if (words.some((w) => w.startsWith(keyword))) kind = 1;
  }
  return kind && kind * 1000 + keyword.length;
}

/** Kategorie mit dem am besten passenden Stichwort oder null. */
export function suggestCategory(name, categories) {
  const key = nameKey(name);
  const words = key.match(/\p{L}+/gu) ?? [];
  let best = 0, found = null;
  for (const c of [...categories].sort(by((c) => c.parentId !== null, (c) => c.sortOrder, (c) => c.id))) {
    for (const keyword of c.keywords) {
      const s = score(key, words, keyword);
      if (s > best) [best, found] = [s, c];
    }
  }
  return found;
}

const UNITS = "g|kg|mg|ml|cl|l|liter|stk|stück|st|pck|pkg|packung|packungen|päckchen|dose|dosen|flasche|flaschen|"
  + "glas|gläser|kiste|kisten|kasten|kästen|bund|becher|beutel|tüte|tüten|rolle|rollen|x|mal";
const NUMBER = "\\d{1,4}(?:[.,]\\d{1,2})?";
const LEADING = new RegExp(`^(${NUMBER})\\s*(?:(${UNITS})\\s)?\\s*(\\D.*)$`, "iu");
const TRAILING = new RegExp(`^(.*\\D)\\s(${NUMBER})\\s*(${UNITS})$`, "iu");

const quantityOf = (number, unit) =>
  ["", "x", "mal"].includes((unit ?? "").toLowerCase()) ? `${number}×` : `${number} ${unit}`;

/** Trennt eine eingetippte Menge vom Namen: „2 Paprika“, „500 g Hack“, „Milch 1,5 l“. „Milch 3,5%“ bleibt ganz.
 * Ein Preis am Ende wird vorher abgetrennt. */
export function parseEntry(text) {
  const [clean, price] = splitPrice(text);
  let m = TRAILING.exec(clean);
  if (m) return { name: m[1].trim(), quantity: quantityOf(m[2], m[3]), price };
  m = LEADING.exec(clean);
  if (m && (m[2] || clean[m[1].length] === " ") && /^\p{L}/u.test(m[3])) {
    return { name: m[3].trim(), quantity: quantityOf(m[1], m[2]), price };
  }
  return { name: clean, quantity: null, price };
}

/** Wie parseEntry, aber ein bekannter Name bleibt ganz, auch wenn er wie eine Menge oder ein Preis aussieht. */
export const readEntry = (s, text) => (productByName(s, text) ? { name: cleanName(text), quantity: null, price: null } : parseEntry(text));

// ---------- Angebotspreis (wie domain/Offers.kt der Android-App) ----------

// Ohne € zählen nur zwei Stellen nach einem Komma: „Milch 1,5“ und „Kuchen 24.12“ sind keine Preise
const TYPED_PRICE = /^(.*\p{L}.*?)\s+(?:(\d{1,4},\d{2})|(\d{1,4}(?:[.,]\d{1,2})?)\s*(?:€|euro))$/iu;

/** „1,5“ aus dem Preisfeld wird zu „1.50“, wie es gespeichert wird. Null ohne gültigen Preis. */
export function parsePrice(text) {
  const m = /^(\d{0,4})(?:[.,](\d{0,2}))?\s*€?$/.exec(text.trim());
  const price = m && `${Number(m[1])}.${(m[2] ?? "").padEnd(2, "0")}`;
  return price === "0.00" ? null : price;
}

/** Trennt einen mit eingetippten Angebotspreis ab: „Butter 1,49“ oder „Butter 2 €“. Ergebnis: [Rest, Preis oder null]. */
export function splitPrice(text) {
  const clean = cleanName(text);
  const m = TYPED_PRICE.exec(clean);
  const price = m && parsePrice(m[2] ?? m[3]);
  return price ? [m[1], price] : [clean, null];
}

/** „1.49“ für die Anzeige: „1,49“. */
export const priceText = (price) => (price ?? "").replace(".", ",");

// ---------- Angebote ----------
// Gespeichert wird „open“, der Montag der Angebotswoche oder ein Zeitraum „von/bis“. Was heute gilt, rechnet jedes Gerät
// selbst aus, genau wie die Android-App (domain/Offers.kt).

export const OFFER_OPEN = "open";
const DAYS = ["Sonntag", "Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag"];
const MONTHS = ["Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember"];

/** Tag als JJJJ-MM-TT in der Zeitzone des Geräts. So lassen sich Tage als Text vergleichen. */
export const dayKey = (d = new Date()) => [d.getFullYear(), d.getMonth() + 1, d.getDate()].map((n) => String(n).padStart(2, "0")).join("-");
const plusDays = (d, days) => new Date(d.getFullYear(), d.getMonth(), d.getDate() + days);
const dateOf = (key) => { const [y, m, d] = key.split("-").map(Number); return new Date(y, m - 1, d); };
const short = (key) => { const d = dateOf(key); return `${d.getDate()}.${d.getMonth() + 1}.`; };
const weekday = (key) => DAYS[dateOf(key).getDay()];

/** Montag dieser Woche als JJJJ-MM-TT, mit weeks = 1 der nächsten. */
export const weekStart = (today = new Date(), weeks = 0) => dayKey(plusDays(today, 7 * weeks - ((today.getDay() + 6) % 7)));

/** Erster und letzter Tag. Null ohne Ende, ohne Angebot und bei Unbekanntem. */
export function offerSpan(offer) {
  const days = /^\d{4}-\d\d-\d\d(\/\d{4}-\d\d-\d\d)?$/.test(offer ?? "") ? offer.split("/") : null;
  return days && { from: days[0], to: days[1] ?? dayKey(plusDays(dateOf(days[0]), 6)), custom: days.length === 2 };
}

/** open, now, next, past oder null (kein Angebot). */
export function offerState(offer, today = new Date()) {
  if (offer === OFFER_OPEN) return "open";
  const span = offerSpan(offer);
  if (!span) return null;
  const now = dayKey(today);
  return span.to < now ? "past" : span.from > now ? "next" : "now";
}

/** Text im Schild und was Vorleseprogramme dazu sagen: nahe Tage mit Wochentag, spätere mit Datum. */
export function offerBadge(offer, price = null, today = new Date()) {
  const state = offerState(offer, today);
  if (!state) return null;
  const percent = price ? `% ${priceText(price)} €` : "%";
  const cost = price ? ` für ${priceText(price)} €` : "";
  if (state === "open") return { state, text: percent, spoken: `im Angebot${cost}` };
  if (state === "past") return { state, text: "% vorbei", spoken: "Angebot abgelaufen" };
  const { from, to } = offerSpan(offer);
  const [day, days, word, spoken] = state === "next" ? [from, 7, "ab", `Angebot${cost} ab`] : [to, 6, "bis", `im Angebot${cost} bis`];
  const near = day <= dayKey(plusDays(today, days));
  const date = dateOf(day);
  return { state, text: `${percent} ${word} ${near ? weekday(day).slice(0, 2) : short(day)}`,
    spoken: `${spoken} ${near ? weekday(day) : `${date.getDate()}. ${MONTHS[date.getMonth()]}`}` };
}

export const offerChoices = (today = new Date()) => [["", "Kein Angebot"], [weekStart(today), "Diese Woche"],
  [weekStart(today, 1), "Nächste Woche"], [OFFER_OPEN, "Ohne Ende"]];

/** Erklärung unter der Auswahl. */
export function offerHint(offer, today = new Date()) {
  const state = offerState(offer, today);
  if (!state) return "";
  if (state === "open") return "Das % bleibt, bis der Artikel abgehakt wird.";
  const { from, to } = offerSpan(offer);
  const day = (key) => `${weekday(key)}, ${short(key)}`;
  if (state === "past") return `Das Angebot galt bis ${day(to)}`;
  if (state === "next") return from === to ? `Nur am ${day(to)}` : `Von ${day(from)} bis ${day(to)}`;
  return `Bis ${day(to)} Nicht gekauft? Dann steht danach „% vorbei“ dran.`;
}

/** Hinweis, wann es einen offenen Artikel nicht gab, sonst null. Wie in der Android-App (domain/Missed.kt). */
export function missedLabel(missed, today = new Date()) {
  if (!/^\d{4}-\d\d-\d\d$/.test(missed ?? "")) return null;
  if (missed >= dayKey(today)) return "heute nicht bekommen";
  return `${missed === dayKey(plusDays(today, -1)) ? "gestern" : `am ${short(missed)}`} nicht bekommen`;
}

/** Eingegebene Tage zum Zeitraum: { offer } oder { error }. Ohne „Von“ gilt das Angebot ab sofort. */
export function offerFromDates(from, to, today = new Date()) {
  const now = dayKey(today);
  if (!to) return { error: "Bitte unter „Bis“ den letzten Tag des Angebots wählen." };
  if (to < now) return { error: "Der Tag unter „Bis“ ist schon vorbei." };
  if (from > to) return { error: "„Von“ liegt nach „Bis“." };
  return { offer: `${from || now}/${to}` };
}

// ---------- Kopie des Server-Stands ----------

export const emptySnapshot = () => ({ cursor: 0, epoch: null, stores: new Map(), categories: new Map(), products: new Map(), items: new Map() });

/** Änderungen aus /sync übernehmen. Gelöschtes verschwindet. */
export function merge(snapshot, answer) {
  for (const section of ["stores", "categories", "products", "items"]) {
    for (const record of answer[section]) {
      if (record.deletedAt) snapshot[section].delete(record.id);
      else snapshot[section].set(record.id, record);
    }
  }
  snapshot.cursor = answer.cursor;
  snapshot.epoch = answer.epoch;
}

export const storeList = (s) => [...s.stores.values()].sort(by((x) => x.sortOrder, (x) => x.name.toLowerCase()));

/** Hauptkategorien in Gangfolge: erst die sortierten, dann der Rest wie vorgegeben, „Sonstiges“ immer zuletzt. */
export function walkOrder(s, order = []) {
  const rank = (c) => (order.includes(c.id) ? order.indexOf(c.id) : Infinity);
  return [...s.categories.values()].filter((c) => !c.parentId)
    .sort(by((c) => c.fallback, rank, (c) => c.sortOrder, (c) => c.name));
}

/** Alle Kategorien für die Auswahl, Unterkategorien direkt unter ihrer Hauptkategorie. */
export const categoryTree = (s) => walkOrder(s).flatMap((main) => [main,
  ...[...s.categories.values()].filter((c) => c.parentId === main.id).sort(by((c) => c.sortOrder, (c) => c.name))]);

export const categoryOf = (s, product) =>
  s.categories.get(product.categoryId) ?? [...s.categories.values()].find((c) => c.fallback);

export const productByName = (s, name) => {
  const key = nameKey(name);
  return [...s.products.values()].find((p) => nameKey(p.name) === key);
};

const itemsOf = (s, storeId) => [...s.items.values()].filter((i) => i.storeId === storeId && s.products.has(i.productId));

export const openCount = (s, storeId) => itemsOf(s, storeId).filter((i) => !i.done).length;

export const openItem = (s, storeId, name) => {
  const product = productByName(s, name);
  return product && itemsOf(s, storeId).find((i) => i.productId === product.id && !i.done);
};

/** Namen der anderen Läden, in denen derselbe Artikel offen steht. */
export const alsoOn = (s, item) => storeList(s)
  .filter((store) => store.id !== item.storeId && itemsOf(s, store.id).some((i) => i.productId === item.productId && !i.done))
  .map((store) => store.name);

/** Offene Einträge eines Ladens, nach Hauptkategorie gruppiert und in Gangfolge. */
export function sections(s, store) {
  const rows = itemsOf(s, store.id).filter((i) => !i.done).map((item) => {
    const product = s.products.get(item.productId);
    return { item, product, category: categoryOf(s, product) };
  });
  return walkOrder(s, store.categoryOrder)
    .map((category) => ({
      category,
      rows: rows.filter((r) => (r.category.parentId ?? r.category.id) === category.id)
        .sort(by((r) => r.category.parentId !== null, (r) => r.category.sortOrder, (r) => nameKey(r.product.name))),
    }))
    .filter((section) => section.rows.length);
}

/** Zuletzt abgehakte Artikel, neueste zuerst. */
export const recentlyDone = (s, storeId, limit = 8) => itemsOf(s, storeId).filter((i) => i.done)
  .sort(by((i) => i.doneAt ?? "")).reverse().slice(0, limit).map((i) => s.products.get(i.productId));

/** Bekannte Artikel zur Eingabe: erst passende Wortanfänge, dann Treffer mitten im Wort. */
export function matchProducts(s, text, limit = 6) {
  const key = nameKey(text);
  if (!key) return [];
  const rank = (name) => (name === key ? 0 : name.startsWith(key) ? 1 : name.includes(` ${key}`) ? 2 : name.includes(key) ? 3 : 4);
  return [...s.products.values()].map((p) => [rank(nameKey(p.name)), p]).filter(([r]) => r < 4)
    .sort(by(([r]) => r, ([, p]) => nameKey(p.name))).slice(0, limit).map(([, p]) => p);
}

/** Sucht in Artikelnamen und Notizen aller Läden, je Laden nach Name sortiert (wie domain/Search.kt der Android-App). */
export function searchItems(s, text) {
  const key = nameKey(text);
  if (!key) return [];
  return storeList(s).flatMap((store) => itemsOf(s, store.id).map((item) => {
    const product = s.products.get(item.productId);
    return { store, item, product, inName: nameKey(product.name).includes(key), inNote: nameKey(item.note ?? "").includes(key) };
  }).filter((hit) => hit.inName || hit.inNote).sort(by((hit) => nameKey(hit.product.name))));
}

/** Zerlegt einen Text in Stücke [Text, ist Treffer], um den Suchbegriff zu markieren. */
export function markParts(text, needle) {
  const words = cleanName(needle).split(" ").map((w) => w.replace(/[\\^$.*+?()[\]{}|/]/g, "\\$&"));
  if (!words[0]) return [[text, false]];
  return text.split(new RegExp(`(${words.join("\\s+")})`, "giu")).map((part, i) => [part, i % 2 === 1]).filter(([part]) => part);
}

/** Ob auf dieser Farbe weiße Schrift besser lesbar ist als schwarze (Leuchtdichte nach WCAG). */
export function whiteTextOn(hex) {
  const [r, g, b] = [1, 3, 5].map((i) => {
    const c = parseInt(hex.slice(i, i + 2), 16) / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  return 1.05 / (0.2126 * r + 0.7152 * g + 0.0722 * b + 0.05) >= 4;
}
