// Orbyx Kuppel-Gateway – Statusseite (nur lesend).
// Holt den Status per Server-Sent Events (/orbyx/v1/status/stream) und füllt alle Elemente mit
// data-bool / data-zahl / data-word / data-livebit. Schlüssel: "Struktur.Variable".
"use strict";

const STREAM = "/orbyx/v1/status/stream";
const GATEWAY_STILL_MS = 12000; // ohne Nachricht so lange -> "Gateway nicht erreichbar"

const ZUSTAENDE = {
  VERBUNDEN: ["SPS verbunden", "ok"],
  VERBINDET: ["SPS: verbinde …", "warn"],
  LIVEBIT_AUSGEFALLEN: ["SPS antwortet nicht (Livebit)", "bad"],
  GETRENNT: ["SPS getrennt", "bad"],
};

let letzteNachricht = 0;
let vorher = {};          // letzte Rohwerte je Schlüssel, für die Hervorhebung
let tabelleAngelegt = false;

function wert(daten, schluessel) {
  const punkt = schluessel.indexOf(".");
  const struktur = daten.werte[schluessel.slice(0, punkt)];
  return struktur ? struktur[schluessel.slice(punkt + 1)] : undefined;
}

function setzeKlasse(el, basis, klasse) {
  el.className = basis + (klasse ? " " + klasse : "");
}

function anzeigen(daten) {
  // Kopf
  const [text, klasse] = ZUSTAENDE[daten.sps.zustand] || [daten.sps.zustand, "neutral"];
  const z = document.getElementById("sps-zustand");
  z.textContent = text;
  setzeKlasse(z, "plakette", klasse);
  document.getElementById("nur-lesen").hidden = !daten.gateway.nurLesen;
  document.getElementById("aktualisiert").textContent =
    "Stand " + new Date(daten.sps.zeit).toLocaleTimeString("de-AT");
  document.getElementById("fuss-version").textContent = "Gateway " + daten.gateway.version;
  document.getElementById("fuss-sps").textContent = daten.gateway.spsAdresse;

  const hatWerte = Object.values(daten.werte).some(s => Object.values(s).some(w => w !== null));
  const ungueltig = document.getElementById("ungueltig");
  ungueltig.hidden = daten.sps.gueltig;
  ungueltig.textContent = hatWerte
    ? "Werte ungültig (" + text + ") – angezeigt werden die zuletzt bekannten Werte."
    : "Keine Werte von der SPS (" + text + ").";
  document.getElementById("inhalt").classList.toggle("ungueltig", !daten.sps.gueltig);

  // Bool-Werte
  document.querySelectorAll("[data-bool]").forEach(el => {
    const w = wert(daten, el.dataset.bool);
    if (w === null || w === undefined) {
      el.textContent = "–";
      setzeKlasse(el, "wert", "unbekannt");
    } else {
      el.textContent = w ? el.dataset.ja : el.dataset.nein;
      setzeKlasse(el, "wert", w ? el.dataset.jaKlasse : el.dataset.neinKlasse);
    }
  });

  // Zahlen mit Umrechnung (z. B. ° x 100)
  document.querySelectorAll("[data-zahl]").forEach(el => {
    const w = wert(daten, el.dataset.zahl);
    const basis = el.classList.contains("wert") ? "wert" : "";
    if (w === null || w === undefined) {
      el.textContent = "–";
      setzeKlasse(el, basis, "unbekannt");
    } else {
      const zahl = w / Number(el.dataset.faktor || 1);
      el.textContent = zahl.toLocaleString("de-AT", {
        minimumFractionDigits: Number(el.dataset.stellen || 0),
        maximumFractionDigits: Number(el.dataset.stellen || 0),
      }) + " " + (el.dataset.einheit || "");
      setzeKlasse(el, basis, "");
    }
  });

  // Words: hexadezimal + gesetzte Bits
  document.querySelectorAll("[data-word]").forEach(el => {
    const w = wert(daten, el.dataset.word);
    if (w === null || w === undefined) {
      el.textContent = "–";
      setzeKlasse(el, "wert mono", "unbekannt");
      return;
    }
    const bits = [];
    for (let i = 0; i < 16; i++) if (w & (1 << i)) bits.push(i);
    el.textContent = "16#" + w.toString(16).toUpperCase().padStart(4, "0") +
      (bits.length ? "  (Bit " + bits.join(", ") + ")" : "");
    setzeKlasse(el, "wert mono", w ? "bad" : "ok");
  });

  // Livebit
  document.querySelectorAll("[data-livebit]").forEach(el => {
    const w = wert(daten, el.dataset.livebit);
    setzeKlasse(el, "livebit", w === true ? "an" : w === false ? "aus" : "");
    el.title = w === null || w === undefined ? "unbekannt" : String(w);
  });

  // Kompass
  const ist = wert(daten, "OUT_IstwerteDrehen.diPositionDrehen");
  const soll = wert(daten, "IN_SollwerteDrehen.diPositionDrehen");
  nadel("kompass-ist", ist);
  nadel("kompass-soll", soll);

  kuppelAnzeigen(daten.kuppel);
  rohwerte(daten);
}

const SHUTTER = {
  OFFEN: ["offen", "aktiv"], ZU: ["zu", "ok"], OEFFNET: ["öffnet", "aktiv"],
  SCHLIESST: ["schließt", "aktiv"], FEHLER: ["Fehler / unklar", "bad"],
};

// Abgeleitete Werte aus der Kuppel-Logik (dome)
function kuppelAnzeigen(k) {
  const s = document.getElementById("shutter-status");
  const [text, klasse] = k ? (SHUTTER[k.shutterStatus] || [k.shutterStatus, "neutral"]) : ["–", "unbekannt"];
  s.textContent = text;
  setzeKlasse(s, "wert", klasse);
  const h = document.getElementById("at-home");
  h.textContent = k && k.atHome ? "ja" : "nein";
  setzeKlasse(h, "wert", k && k.atHome ? "ok" : "neutral");
}

// Kompassnadel: fortlaufender Winkel, damit die Animation über Nord (359° -> 0°) den kurzen Weg nimmt
const nadelWinkel = {};
function nadel(id, wertX100) {
  const el = document.getElementById(id);
  if (wertX100 === null || wertX100 === undefined) {
    el.style.visibility = "hidden";
    return;
  }
  el.style.visibility = "visible";
  const ziel = wertX100 / 100;
  const alt = nadelWinkel[id];
  let neu = ziel;
  if (alt !== undefined) {
    const diff = ((ziel - alt) % 360 + 540) % 360 - 180; // kürzester Weg, -180..180
    neu = alt + diff;
  }
  nadelWinkel[id] = neu;
  if (alt === undefined) {
    // erster Wert nach dem Laden: ohne Animation setzen (sonst dreht sie von 0° den langen Weg)
    el.style.transition = "none";
    el.style.transform = "rotate(" + neu + "deg)";
    el.getBoundingClientRect();
    el.style.transition = "";
    return;
  }
  el.style.transform = "rotate(" + neu + "deg)";
}

function rohwerte(daten) {
  const ziel = document.getElementById("rohwerte-tabellen");
  if (!tabelleAngelegt) {
    for (const [struktur, vars] of Object.entries(daten.werte)) {
      const tabelle = document.createElement("table");
      const titel = tabelle.createCaption();
      titel.textContent = struktur;
      for (const name of Object.keys(vars)) {
        const zeile = tabelle.insertRow();
        zeile.insertCell().textContent = name;
        const zelle = zeile.insertCell();
        zelle.id = "roh-" + struktur + "." + name;
      }
      ziel.appendChild(tabelle);
    }
    tabelleAngelegt = true;
  }
  for (const [struktur, vars] of Object.entries(daten.werte)) {
    for (const [name, w] of Object.entries(vars)) {
      const schluessel = struktur + "." + name;
      const zelle = document.getElementById("roh-" + schluessel);
      if (!zelle) continue;
      zelle.textContent = w === null ? "–" : String(w);
      if (schluessel in vorher && vorher[schluessel] !== w) {
        zelle.classList.remove("geaendert");
        void zelle.offsetWidth; // Animation neu starten
        zelle.classList.add("geaendert");
      }
      vorher[schluessel] = w;
    }
  }
}

function verbinden() {
  const quelle = new EventSource(STREAM);
  quelle.addEventListener("status", e => {
    letzteNachricht = Date.now();
    document.getElementById("gateway-weg").hidden = true;
    anzeigen(JSON.parse(e.data));
  });
  quelle.addEventListener("ping", () => {
    letzteNachricht = Date.now();
    document.getElementById("gateway-weg").hidden = true;
  });
  quelle.onerror = () => {
    // EventSource verbindet selbst neu; bis dahin deutlich anzeigen
    document.getElementById("gateway-weg").hidden = false;
  };
}

function waechter() {
  if (Date.now() - letzteNachricht > GATEWAY_STILL_MS) {
    document.getElementById("gateway-weg").hidden = false;
    document.getElementById("inhalt").classList.add("ungueltig");
  }
}

letzteNachricht = Date.now();
verbinden();
setInterval(waechter, 1000);
