"use strict";

// Orbyx Kuppel-Simulator – Ansicht und Ereignisknöpfe.
// Die Seite liest den Zustand per Server-Sent Events (/strom) und wirkt nur auf Simulator-Ereignisse
// (Störungen, Bedienpult vor Ort, Klima) – nie auf IN_* (das ist allein Sache des Gateways).

// ---- Daten ---------------------------------------------------------------------------------------------

let daten = null;
let neueDaten = false;

const strom = new EventSource("strom");
const stromPlakette = document.getElementById("strom");
strom.onopen = () => {
  stromPlakette.textContent = "Simulator live";
  stromPlakette.className = "plakette ok";
};
strom.onerror = () => {
  stromPlakette.textContent = "Simulator getrennt";
  stromPlakette.className = "plakette fehler";
};
let letzteDatenZeit = 0;
strom.onmessage = (e) => {
  daten = JSON.parse(e.data);
  neueDaten = true;
  letzteDatenZeit = Date.now();
};

// Rückfallebene: kommt über den Datenstrom nichts an (manche Browser/Proxys puffern ihn), selbst abfragen
let abfrageLaeuft = false;
setInterval(() => {
  if (Date.now() - letzteDatenZeit < 2000 || abfrageLaeuft) return;
  abfrageLaeuft = true;
  fetch("zustand", { cache: "no-store" }).then((r) => r.ok ? r.json() : Promise.reject()).then((z) => {
    daten = z;
    neueDaten = true;
    stromPlakette.textContent = "Simulator live (Abfrage)";
    stromPlakette.className = "plakette ok";
  }).catch(() => {
    stromPlakette.textContent = "Simulator getrennt";
    stromPlakette.className = "plakette fehler";
  }).finally(() => { abfrageLaeuft = false; });
}, 200);

function wert(schluessel) {
  return daten ? daten.werte[schluessel] : undefined;
}

function an(schluessel) {
  return wert(schluessel) === true;
}

function senden(pfad) {
  return fetch(pfad, { method: "POST" }).then((r) => {
    if (!r.ok) return r.text().then((t) => meldung("Fehler: " + t));
  }).catch(() => meldung("Simulator nicht erreichbar"));
}

function meldung(text) {
  const fuss = document.getElementById("fuss");
  fuss.dataset.meldung = text;
  fuss.dataset.meldungBis = String(Date.now() + 4000);
}

// ---- Geometrie -----------------------------------------------------------------------------------------

const GRAD = Math.PI / 180;
const CX = 260, CY = 232, R = 148;           // Kuppelmitte (Höhe des Rings) und Radius in der Seitenansicht
const NEIGUNG = 16 * GRAD;                   // Kamera schaut leicht von oben
const SN = Math.sin(NEIGUNG), CN = Math.cos(NEIGUNG);
const RC = R * 0.93, CONTAINER_H = 150;      // Container (achteckig) unter der Kuppel
const SPALT_BREITE = 0.21;                   // halbe Spaltbreite (Anteil vom Radius)
const SPALT_ENDE = 95;                       // Spalt reicht vom Horizont bis knapp über den Zenit (°)

function norm(g) {
  return ((g % 360) + 360) % 360;
}

function kurz(d) {
  return ((d % 360) + 540) % 360 - 180;
}

// Punkt auf der Kugel (Einheitsradius) – X Ost, Y Nord, Z oben; Azimut im Uhrzeigersinn von Nord
function kugel(azGrad, elGrad, r) {
  const az = azGrad * GRAD, el = elGrad * GRAD, c = Math.cos(el);
  return [r * c * Math.sin(az), r * c * Math.cos(az), r * Math.sin(el)];
}

// Seitenansicht: Kamera steht bei Azimut kameraAz und blickt zur Mitte
function seite(p, kameraAz) {
  const dreh = (kameraAz - 180) * GRAD;      // Welt so drehen, dass die Kamera im Süden steht
  const x = p[0] * Math.cos(dreh) - p[1] * Math.sin(dreh);
  const y = p[0] * Math.sin(dreh) + p[1] * Math.cos(dreh);
  return { x: CX + x * R, y: CY - (y * SN + p[2] * CN) * R, t: -y * CN + p[2] * SN };
}

function oben(p) {
  return { x: p[0] * 100, y: -p[1] * 100, t: p[2] };
}

// Punkt im Spalt: Spaltmitte bei Azimut a, Höhe e (0 = Horizont, 90 = Zenit, > 90 = hinter dem Zenit),
// seitlicher Versatz q (Anteil vom Radius)
function spaltPunkt(a, e, q, r) {
  const sa = Math.sin(a * GRAD), ca = Math.cos(a * GRAD);
  const ce = Math.cos(e * GRAD), se = Math.sin(e * GRAD);
  const x = ce * sa + q * ca, y = ce * ca - q * sa, z = se;
  const l = Math.hypot(x, y, z);
  return [r * x / l, r * y / l, r * z / l];
}

// Band entlang des Spalts von e0 bis e1 als Vierecke (für Spalt, Shutter)
function band(a, e0, e1, q, r, projektion) {
  const vierecke = [];
  if (e1 - e0 < 0.05) return vierecke;
  const schritte = Math.max(1, Math.ceil((e1 - e0) / 4));
  for (let i = 0; i < schritte; i++) {
    const ea = e0 + (e1 - e0) * i / schritte, eb = e0 + (e1 - e0) * (i + 1) / schritte;
    const ecken = [spaltPunkt(a, ea, -q, r), spaltPunkt(a, ea, q, r), spaltPunkt(a, eb, q, r), spaltPunkt(a, eb, -q, r)]
      .map(projektion);
    const t = ecken.reduce((s, p) => s + p.t, 0) / 4;
    vierecke.push({ ecken, t });
  }
  return vierecke;
}

function polygon(ecken, klasse, stil) {
  return `<polygon points="${ecken.map((p) => p.x.toFixed(1) + "," + p.y.toFixed(1)).join(" ")}"` +
    (klasse ? ` class="${klasse}"` : "") + (stil ? ` style="${stil}"` : "") + "/>";
}

// Linie über Kugelpunkte, nur die vorderen Stücke (t > 0)
function sichtbareLinie(punkte, klasse) {
  let svg = "", stueck = [];
  const fertig = () => {
    if (stueck.length > 1) {
      svg += `<polyline class="${klasse}" points="${stueck.map((p) => p.x.toFixed(1) + "," + p.y.toFixed(1)).join(" ")}"/>`;
    }
    stueck = [];
  };
  for (const p of punkte) {
    if (p.t > 0.005) stueck.push(p); else fertig();
  }
  fertig();
  return svg;
}

function grau(helligkeit) {
  const v = Math.round(Math.max(0, Math.min(1, helligkeit)) * 255);
  return `rgb(${v},${v},${Math.min(255, v + 4)})`;
}

function spaltFarbe() {
  if (an("OUT_Status.bLichtKuppelWeiß")) return "#fff1c9";
  if (an("OUT_Status.bLichtKuppelRot")) return "#d42a2a";
  return "#141a2b";
}

// ---- Seitenansicht ---------------------------------------------------------------------------------------

function zeichneSeite(az, shutterAnteil, kameraAz) {
  const P = (p) => seite(p, kameraAz);
  let s = `<defs>
    <radialGradient id="kuppel-verlauf" cx="38%" cy="28%" r="80%">
      <stop offset="0%" stop-color="#ffffff"/><stop offset="55%" stop-color="#dfe2e6"/><stop offset="100%" stop-color="#a9afb8"/>
    </radialGradient>
    <linearGradient id="container-verlauf" x1="0" x2="1">
      <stop offset="0%" stop-color="#b5bac2"/><stop offset="45%" stop-color="#eceef1"/><stop offset="100%" stop-color="#a3a9b2"/>
    </linearGradient>
    <radialGradient id="schein"><stop offset="0%" stop-color="#fff6d8" stop-opacity=".9"/><stop offset="100%" stop-color="#fff6d8" stop-opacity="0"/></radialGradient>
    <radialGradient id="schein-rot"><stop offset="0%" stop-color="#ff4a3d" stop-opacity=".9"/><stop offset="100%" stop-color="#ff4a3d" stop-opacity="0"/></radialGradient>
  </defs>`;

  // Boden und Schatten
  const yOben = CY + 8, yUnten = CY + 8 + CONTAINER_H, rcy = RC * SN;
  s += `<line class="boden" x1="10" y1="${yUnten + rcy + 4}" x2="510" y2="${yUnten + rcy + 4}"/>`;
  s += `<ellipse class="schatten" cx="${CX + 10}" cy="${yUnten + rcy + 2}" rx="${RC + 30}" ry="${rcy * 0.6}"/>`;

  // Container: Zylinder mit acht Flächen, steht fest (dreht nicht mit)
  s += `<path class="container" d="M${CX - RC},${yOben} L${CX - RC},${yUnten} A${RC},${rcy} 0 0 0 ${CX + RC},${yUnten}` +
    ` L${CX + RC},${yOben} A${RC},${rcy} 0 0 1 ${CX - RC},${yOben} Z"/>`;
  const dreh = (kameraAz - 180) * GRAD;
  const flaeche = (azGrad) => {
    // Mittelpunkt einer Containerfläche: x-Position, Tiefe (y < 0 = vorne) und Verkürzung
    const a = azGrad * GRAD;
    const x0 = Math.sin(a), y0 = Math.cos(a);
    const x = x0 * Math.cos(dreh) - y0 * Math.sin(dreh);
    const y = x0 * Math.sin(dreh) + y0 * Math.cos(dreh);
    return { x: CX + x * RC * 0.924, versatz: -y * rcy * 0.924, sichtbar: y < -0.15, breite: -y };
  };
  for (let k = 0; k < 8; k++) {
    const a = (22.5 + 45 * k) * GRAD;
    const x0 = Math.sin(a), y0 = Math.cos(a);
    const x = x0 * Math.cos(dreh) - y0 * Math.sin(dreh);
    const y = x0 * Math.sin(dreh) + y0 * Math.cos(dreh);
    if (y < 0) {
      const xs = CX + x * RC, v = -y * rcy;
      s += `<line class="container-kante" x1="${xs}" y1="${yOben + v}" x2="${xs}" y2="${yUnten + v}"/>`;
    }
  }
  // Tür mit Lampe (Süden), Lüftungsgitter (Südost, Südwest), Heizung (Westen und Osten)
  const tuer = flaeche(180);
  if (tuer.sichtbar) {
    const b = 46 * tuer.breite, y1 = yUnten + tuer.versatz - 6;
    s += `<rect class="tuer" x="${tuer.x - b / 2}" y="${y1 - 104}" width="${b}" height="104" rx="2"/>`;
    const weiss = an("OUT_Status.bLichtContainerWeiß"), rot = an("OUT_Status.bLichtContainerRot");
    const ly = y1 - 116;
    if (weiss || rot) {
      s += `<ellipse cx="${tuer.x}" cy="${ly + 40}" rx="${70 * tuer.breite + 10}" ry="60" fill="url(#${weiss ? "schein" : "schein-rot"})"/>`;
    }
    s += `<circle cx="${tuer.x}" cy="${ly}" r="5" ${weiss ? 'fill="#fff6d8" style="filter:drop-shadow(0 0 6px #fff1c0)"'
      : rot ? 'fill="#ff4a3d" style="filter:drop-shadow(0 0 6px #ff4a3d)"' : 'class="lampe-aus"'}/>`;
  }
  const luefter = an("OUT_Status.bLüfterEin/Aus");
  for (const az of [135, 225]) {
    const f = flaeche(az);
    if (!f.sichtbar) continue;
    const b = 40 * f.breite, y1 = yOben + f.versatz + 26;
    let g = `<g class="lueftung${luefter ? " an" : ""}"><rect x="${f.x - b / 2}" y="${y1}" width="${b}" height="30" rx="2"/>`;
    for (let i = 1; i <= 5; i++) {
      g += `<line x1="${f.x - b / 2 + 3}" y1="${y1 + i * 5}" x2="${f.x + b / 2 - 3}" y2="${y1 + i * 5}"${luefter ? ' stroke-dasharray="4 4"' : ""}/>`;
    }
    s += g + "</g>";
  }
  const heizung = an("OUT_Status.bHeizungEin/Aus");
  for (const az of [90, 270]) {
    const f = flaeche(az);
    if (!f.sichtbar) continue;
    const b = 36 * f.breite, y1 = yUnten + f.versatz - 40;
    let punkte = [];
    for (let i = 0; i <= 8; i++) punkte.push(`${(f.x - b / 2 + b * i / 8).toFixed(1)},${y1 + (i % 2 ? 0 : 12)}`);
    s += `<polyline class="heizung${heizung ? " an" : ""}" points="${punkte.join(" ")}"/>`;
  }

  // Ring zwischen Container und Kuppel
  s += `<path class="ring" d="M${CX - R},${CY} A${R},${R * SN} 0 0 0 ${CX + R},${CY} L${CX + R},${CY + 9}` +
    ` A${R},${R * SN} 0 0 1 ${CX - R},${CY + 9} Z"/>`;

  // Kuppel (obere Halbkugel): oberer Halbkreis + vordere Hälfte der Grundellipse
  s += `<path class="kuppel-koerper" d="M${CX - R},${CY} A${R},${R} 0 0 1 ${CX + R},${CY} A${R},${R * SN} 0 0 1 ${CX - R},${CY} Z"/>`;

  // Geodätische Linien drehen mit der Kuppel
  for (let k = 0; k < 12; k++) {
    const pkt = [];
    for (let e = 0; e <= 90; e += 5) pkt.push(P(kugel(az + 15 + k * 30, e, 1)));
    s += sichtbareLinie(pkt, "geo");
  }
  for (const e of [20, 40, 60, 77]) {
    const pkt = [];
    for (let a = 0; a <= 360; a += 5) pkt.push(P(kugel(az + a, e, 1)));
    s += sichtbareLinie(pkt, "geo");
  }
  for (let k = 0; k < 12; k++) {
    for (const e of [20, 40, 60]) {
      const p = P(kugel(az + 15 + k * 30 + (e === 40 ? 15 : 0), e, 1));
      if (p.t > 0.05) s += `<circle class="geo-punkt" cx="${p.x.toFixed(1)}" cy="${p.y.toFixed(1)}" r="1.8"/>`;
    }
  }

  // Führungsschienen des Shutters (über die ganze Kuppel)
  for (const q of [-SPALT_BREITE * 1.12, SPALT_BREITE * 1.12]) {
    const pkt = [];
    for (let e = 0; e <= 180; e += 4) pkt.push(P(spaltPunkt(az, e, q, 1.01)));
    s += sichtbareLinie(pkt, "geo").replaceAll('class="geo"', 'class="geo" style="stroke:#7f8691;stroke-width:2"');
  }

  // Offener Teil des Spalts (Innenraum, bei Licht hell) und Shutter (fährt von unten nach oben über den Zenit)
  const offenBis = shutterAnteil * SPALT_ENDE;
  const innen = spaltFarbe();
  for (const v of band(az, 0, offenBis, SPALT_BREITE, 1.0, P)) {
    if (v.t > 0) s += polygon(v.ecken, null, `fill:${innen};stroke:${innen};stroke-width:.6`);
  }
  for (const v of band(az, offenBis, offenBis + SPALT_ENDE, SPALT_BREITE * 1.05, 1.035, P)) {
    if (v.t <= 0) continue;
    const farbe = grau(0.72 + 0.26 * v.t);
    s += polygon(v.ecken, null, `fill:${farbe};stroke:${farbe};stroke-width:.6`);
  }
  // Kanten des Shutters
  for (const q of [-SPALT_BREITE * 1.05, SPALT_BREITE * 1.05]) {
    const pkt = [];
    for (let e = offenBis; e <= offenBis + SPALT_ENDE + 0.01; e += 3) pkt.push(P(spaltPunkt(az, e, q, 1.035)));
    s += sichtbareLinie(pkt, "geo").replaceAll('class="geo"', 'class="geo" style="stroke:#8d939d;stroke-width:1.2"');
  }
  const unten = P(spaltPunkt(az, offenBis, 0, 1.035));
  if (unten.t > 0) {
    const l = P(spaltPunkt(az, offenBis, -SPALT_BREITE * 1.05, 1.035)), r = P(spaltPunkt(az, offenBis, SPALT_BREITE * 1.05, 1.035));
    s += `<line x1="${l.x}" y1="${l.y}" x2="${r.x}" y2="${r.y}" style="stroke:#6e7681;stroke-width:2"/>`;
  }

  s += `<text class="beschriftung" x="12" y="20">Blick von ${richtungName(kameraAz)}</text>`;
  document.getElementById("seite").innerHTML = s;
}

// ---- Draufsicht ------------------------------------------------------------------------------------------

function zeichneOben(az, shutterAnteil, kameraAz, sollAz, homeAz) {
  let s = `<circle r="100" fill="#d9dce1" stroke="#9aa1ac" stroke-width="1.5"/>`;
  for (const e of [40, 70]) s += `<circle r="${(Math.cos(e * GRAD) * 100).toFixed(1)}" fill="none" stroke="#b3b8c0" stroke-width=".8"/>`;
  for (let k = 0; k < 12; k++) {
    const p = oben(kugel(az + 15 + k * 30, 0, 1)), q = oben(kugel(az + 15 + k * 30, 70, 1));
    s += `<line x1="${q.x.toFixed(1)}" y1="${q.y.toFixed(1)}" x2="${p.x.toFixed(1)}" y2="${p.y.toFixed(1)}" stroke="#b3b8c0" stroke-width=".8"/>`;
  }
  const offenBis = shutterAnteil * SPALT_ENDE;
  const innen = spaltFarbe();
  for (const v of band(az, 0, offenBis, SPALT_BREITE, 1.0, oben)) s += polygon(v.ecken, null, `fill:${innen};stroke:${innen};stroke-width:.6`);
  for (const v of band(az, offenBis, offenBis + SPALT_ENDE, SPALT_BREITE * 1.05, 1.0, oben)) {
    s += polygon(v.ecken, null, "fill:#eef0f2;stroke:#eef0f2;stroke-width:.6");
  }
  for (const q of [-SPALT_BREITE * 1.05, SPALT_BREITE * 1.05]) {
    const pkt = [];
    for (let e = offenBis; e <= offenBis + SPALT_ENDE + 0.01; e += 3) pkt.push(oben(spaltPunkt(az, e, q, 1)));
    s += `<polyline fill="none" stroke="#8d939d" stroke-width="1" points="${pkt.map((p) => p.x.toFixed(1) + "," + p.y.toFixed(1)).join(" ")}"/>`;
  }
  // Himmelsrichtungen
  for (const [t, a] of [["N", 0], ["O", 90], ["S", 180], ["W", 270]]) {
    const x = Math.sin(a * GRAD) * 111, y = -Math.cos(a * GRAD) * 111;
    s += `<text x="${x.toFixed(1)}" y="${(y + 4).toFixed(1)}" text-anchor="middle" fill="#8b949e" font-size="11">${t}</text>`;
  }
  const marke = (a, r1, r2, farbe, breite) => {
    const x1 = Math.sin(a * GRAD) * r1, y1 = -Math.cos(a * GRAD) * r1, x2 = Math.sin(a * GRAD) * r2, y2 = -Math.cos(a * GRAD) * r2;
    return `<line x1="${x1.toFixed(1)}" y1="${y1.toFixed(1)}" x2="${x2.toFixed(1)}" y2="${y2.toFixed(1)}" stroke="${farbe}" stroke-width="${breite}" stroke-linecap="round"/>`;
  };
  if (homeAz !== undefined) s += marke(homeAz, 100, 106, "#3fb950", 3);
  if (sollAz !== undefined && sollAz !== null) {
    s += marke(sollAz, 0, 98, "#58a6ff", 1.2).replace("/>", ' stroke-dasharray="4 3"/>');
    s += marke(sollAz, 101, 108, "#58a6ff", 4);
  }
  s += marke(kameraAz, 114, 119, "#d29922", 5);
  s += `<circle r="3" fill="#3a3f48"/>`;
  document.getElementById("oben").innerHTML = s;
}

function richtungName(az) {
  return ["Norden", "Nordosten", "Osten", "Südosten", "Süden", "Südwesten", "Westen", "Nordwesten"][Math.round(norm(az) / 45) % 8];
}

// ---- Animation -------------------------------------------------------------------------------------------

let kameraAz = 180;
let folgen = false;
let anzeige = null;           // geglättete Werte für flüssige Bewegung
let letzteZeit = 0;

function bild(zeit) {
  requestAnimationFrame(bild);
  if (!daten) return;
  const m = daten.modell;
  const spanne = m.shutterOffen - m.shutterZu;
  const ziel = {
    az: m.azimut,
    sh: spanne === 0 ? 0 : Math.max(0, Math.min(1, (m.shutter - m.shutterZu) / spanne)),
    kam: folgen ? norm(m.azimut + 180) : kameraAz,
  };
  const dt = Math.min(0.2, (zeit - letzteZeit) / 1000 || 0);
  letzteZeit = zeit;
  let geaendert = neueDaten;
  if (!anzeige) {
    anzeige = { ...ziel };
    geaendert = true;
  } else {
    const k = 1 - Math.exp(-dt / 0.12);
    const vorher = { ...anzeige };
    anzeige.az = norm(anzeige.az + kurz(ziel.az - anzeige.az) * k);
    anzeige.sh += (ziel.sh - anzeige.sh) * k;
    anzeige.kam = norm(anzeige.kam + kurz(ziel.kam - anzeige.kam) * Math.min(1, k * 0.6));
    if (Math.abs(kurz(vorher.az - anzeige.az)) > 0.01 || Math.abs(vorher.sh - anzeige.sh) > 0.0005
      || Math.abs(kurz(vorher.kam - anzeige.kam)) > 0.01) geaendert = true;
  }
  if (!geaendert) return;
  const soll = wert("IN_SollwerteDrehen.diPositionDrehen");
  zeichneSeite(anzeige.az, anzeige.sh, anzeige.kam);
  zeichneOben(anzeige.az, anzeige.sh, anzeige.kam, soll === undefined ? null : soll / 100, m.homeAzimut);
  if (neueDaten) {
    neueDaten = false;
    tafelnAktualisieren();
  }
}
requestAnimationFrame(bild);

document.querySelectorAll("[data-kamera]").forEach((b) => b.addEventListener("click", () => {
  kameraAz = norm((folgen && anzeige ? anzeige.kam : kameraAz) + Number(b.dataset.kamera));
  folgen = false;
  document.getElementById("folgen").checked = false;
}));
document.getElementById("folgen").addEventListener("change", (e) => {
  folgen = e.target.checked;
  if (!folgen && anzeige) kameraAz = anzeige.kam;
});

// ---- Zustand der SPS -------------------------------------------------------------------------------------

const ALARM_BITS = ["Not-Halt", "Luke offen", "SPS-Alarm", "Drehantrieb blockiert", "Shutter klemmt"];

function zahl(v, faktor, stellen, einheit) {
  return v === undefined ? "–" : (v / faktor).toLocaleString("de-AT", { minimumFractionDigits: stellen, maximumFractionDigits: stellen }) + " " + einheit;
}

function lampe(name, text, klasse) {
  return `<div class="lampe ${klasse || ""}"><span><i class="punkt"></i>${name}</span><b>${text}</b></div>`;
}

function janein(schluessel, ja, nein, kJa, kNein) {
  const v = wert(schluessel);
  if (v === undefined) return ["–", ""];
  return v ? [ja, kJa] : [nein, kNein];
}

function tafelnAktualisieren() {
  const m = daten.modell;
  const l = [];
  l.push("<h3>SPS</h3>");
  l.push(lampe("Livebit", an("OUT_Status.bLivebit") ? "1" : "0", an("OUT_Status.bLivebit") ? "ok" : ""));
  l.push(lampe("Bereit", ...janein("OUT_Status.bBereit", "bereit", "nicht bereit", "ok", "warn")));
  l.push(lampe("Betriebsart", m.local ? "Local (vor Ort)" : "Remote", m.local ? "warn" : "ok"));
  l.push(lampe("Neustart", m.neustartRestS > 0 ? "läuft (" + m.neustartRestS.toFixed(1) + " s)" : "–", m.neustartRestS > 0 ? "warn" : ""));
  l.push("<h3>Sicherheit</h3>");
  l.push(lampe("Not-Halt", ...janein("OUT_Status.bNotHalt", "OK", "AUSGELÖST", "ok", "fehler")));
  l.push(lampe("Sicherheitsluke", ...janein("OUT_Status.bSicherheitsluke", "geschlossen", "OFFEN", "ok", "fehler")));
  l.push(lampe("Wetterstation", ...janein("OUT_Status.bWetterstation", "OK", "nicht OK", "ok", "warn")));
  l.push(lampe("Summenalarm", ...janein("OUT_Status.bSummenalarm", "ALARM", "kein Alarm", "fehler", "ok")));
  l.push(lampe("Summenwarnung", ...janein("OUT_Status.bSummenwarnung", "Warnung", "keine", "warn", "ok")));
  const aw = wert("OUT_Status.wAlarmword") || 0;
  const bits = ALARM_BITS.filter((_, i) => aw & (1 << i));
  l.push(lampe("Alarmword", "16#" + aw.toString(16).toUpperCase().padStart(4, "0") + (bits.length ? " · " + bits.join(", ") : ""), aw ? "fehler" : ""));
  l.push("<h3>Drehen</h3>");
  l.push(lampe("Ist", zahl(wert("OUT_IstwerteDrehen.diPositionDrehen"), 100, 2, "°")));
  l.push(lampe("Soll (Gateway)", zahl(wert("IN_SollwerteDrehen.diPositionDrehen"), 100, 2, "°")));
  l.push(lampe("Geschwindigkeit", zahl(wert("OUT_IstwerteDrehen.iGeschwindigkeitDrehen"), 100, 2, "°/s")));
  l.push(lampe("Bewegung", ...janein("OUT_Status.bDrehenBewegung", m.tippDrehen ? "tippt (vor Ort)" : m.referenzFahrt ? "Referenzfahrt" : "dreht", "steht", "aktiv", "")));
  l.push(lampe("In Position", ...janein("OUT_Status.bDrehenInPosition", "ja", "nein", "ok", "")));
  l.push(lampe("Referenziert", ...janein("OUT_Status.bDrehantriebGenullt/referenziert", "ja", "NEIN", "ok", "warn")));
  l.push("<h3>Shutter</h3>");
  l.push(lampe("Ist", zahl(wert("OUT_IstwerteShutter.diPositionShutter"), 100, 1, "°") + " (zu " + m.shutterZu + "°, offen " + m.shutterOffen + "°)"));
  l.push(lampe("Bewegung", ...janein("OUT_Status.bShutterBewegung", m.tippShutter ? "tippt (vor Ort)" : "fährt", "steht", "aktiv", "")));
  l.push(lampe("In Position", ...janein("OUT_Status.bShutterInPosition", "ja", "nein", "ok", "")));
  l.push("<h3>Geräte</h3>");
  for (const [name, k] of [["Licht Kuppel weiß", "OUT_Status.bLichtKuppelWeiß"], ["Licht Kuppel rot", "OUT_Status.bLichtKuppelRot"],
    ["Licht Container weiß", "OUT_Status.bLichtContainerWeiß"], ["Licht Container rot", "OUT_Status.bLichtContainerRot"],
    ["Lüfter", "OUT_Status.bLüfterEin/Aus"], ["Heizung", "OUT_Status.bHeizungEin/Aus"]]) {
    l.push(lampe(name, ...janein(k, "ein", "aus", "aktiv", "")));
  }
  document.getElementById("lampen").innerHTML = l.join("");

  document.getElementById("w-azimut").textContent = zahl(wert("OUT_IstwerteDrehen.diPositionDrehen"), 100, 1, "°");
  document.getElementById("w-shutter").textContent = zahl(wert("OUT_IstwerteShutter.diPositionShutter"), 100, 1, "°");
  document.getElementById("opcua").textContent = daten.opcua;
  document.getElementById("kamera-text").textContent = folgen ? "folgt dem Spalt" : "Blick von " + richtungName(kameraAz);

  knoepfeAktualisieren();
  pultAktualisieren(m);
  klimaAktualisieren();
  protokollAktualisieren();

  const fuss = document.getElementById("fuss");
  const text = "OPC UA " + daten.opcua + " · Handshake " + m.handshake + " · Zeitfaktor " + m.zeitfaktor +
    " · Störungen auch im OPC-UA-Ordner „Simulator“ schaltbar";
  fuss.textContent = Number(fuss.dataset.meldungBis || 0) > Date.now() ? fuss.dataset.meldung : text;
}

// ---- Ereignisse ------------------------------------------------------------------------------------------

const GRUPPEN = [
  { titel: "Sicherheit", knoepfe: [
    { stoerung: "NOT_HALT", aus: "Not-Halt drücken", an: "Not-Halt entriegeln", info: "Stoppt sofort jede Bewegung, Alarm bis zum Quittieren." },
    { stoerung: "SICHERHEITSLUKE_OFFEN", aus: "Sicherheitsluke öffnen", an: "Luke schließen", info: "Jemand steigt ein: Bewegung gesperrt, Alarm." },
    { stoerung: "SUMMENALARM", aus: "SPS-Alarm (sonstiger)", an: "SPS-Alarm beheben", info: "Irgendein anderer Alarm der SPS (z. B. Motorschutz)." },
  ] },
  { titel: "Antriebe", knoepfe: [
    { stoerung: "ANTRIEB_BLOCKIERT", aus: "Drehantrieb blockiert (Eis)", an: "Drehantrieb frei", info: "Kuppel dreht nicht weiter; nach einigen Sekunden Alarm." },
    { stoerung: "SHUTTER_KLEMMT", aus: "Shutter klemmt", an: "Shutter frei", info: "Shutter bleibt stehen (Zwischenstellung); nach einigen Sekunden Alarm." },
    { ereignis: "referenzVerlieren", text: "Referenz verloren", info: "Geberfehler: Drehantrieb nicht mehr referenziert (Home suchen nötig)." },
  ] },
  { titel: "Wetter", knoepfe: [
    { stoerung: "WETTERSTATION_NICHT_OK", aus: "Regen / Wind (Wetterstation)", an: "Wetter wieder gut", warnung: true, info: "Wetterstation meldet „nicht OK“ (Warnung, kein Alarm)." },
    { szenario: "regen", text: "Regenschauer", info: "Wetterstation nicht OK, hohe Feuchte, kühler." },
    { szenario: "kalt", text: "Kalte, feuchte Nacht", info: "Frost oben, hohe Feuchte – Tau-/Eisgefahr." },
    { szenario: "normal", text: "Klima normal", info: "Wetter OK und Klimawerte aus sim.yaml." },
  ] },
  { titel: "SPS", knoepfe: [
    { stoerung: "LIVEBIT_EINGEFROREN", aus: "SPS hängt (Livebit steht)", an: "SPS läuft wieder", info: "Livebit wechselt nicht mehr – das Gateway muss das erkennen." },
    { ereignis: "neustart", text: "SPS-Neustart (5 s)", info: "Stoppt alles, 5 s keine Antwort auf Befehle, danach nicht referenziert." },
  ] },
];

const SZENARIEN = {
  regen: { stoerung: true, umgebung: { temperaturOben: 7, temperaturUnten: 9, feuchteOben: 96, feuchteUnten: 88 } },
  kalt: { stoerung: null, umgebung: { temperaturOben: -4, temperaturUnten: 2, feuchteOben: 90, feuchteUnten: 82 } },
  normal: { stoerung: false, umgebung: { temperaturOben: 12.5, temperaturUnten: 10, feuchteOben: 55, feuchteUnten: 60 } },
};

function ereignisseAufbauen() {
  const ziel = document.getElementById("ereignisse");
  let html = "";
  GRUPPEN.forEach((g, gi) => {
    html += `<div class="gruppe"><h3>${g.titel}</h3><div class="knoepfe">`;
    g.knoepfe.forEach((k, ki) => {
      const klasse = k.stoerung ? (k.warnung ? "warnung" : "") : "ereignis";
      html += `<button type="button" class="${klasse}" data-g="${gi}" data-k="${ki}" title="${k.info}">${k.text || k.aus}</button>`;
    });
    html += "</div></div>";
  });
  html += `<p class="erklaerung">Gestrichelt = einmaliges Ereignis. Alarme bleiben gespeichert, bis die Ursache weg ist und
    quittiert wird (Reset vom Gateway oder „Quittieren“ am Pult).</p>`;
  ziel.innerHTML = html;
  ziel.querySelectorAll("button").forEach((b) => b.addEventListener("click", () => {
    const k = GRUPPEN[b.dataset.g].knoepfe[b.dataset.k];
    if (k.stoerung) {
      const aktiv = daten && daten.stoerungen.includes(k.stoerung);
      senden(`stoerung?name=${k.stoerung}&aktiv=${!aktiv}`);
    } else if (k.ereignis) {
      senden(`ereignis?name=${k.ereignis}`);
    } else if (k.szenario) {
      const s = SZENARIEN[k.szenario];
      if (s.stoerung !== null) senden(`stoerung?name=WETTERSTATION_NICHT_OK&aktiv=${s.stoerung}`);
      senden("umgebung?" + new URLSearchParams(s.umgebung));
    }
  }));
}
ereignisseAufbauen();

function knoepfeAktualisieren() {
  document.querySelectorAll("#ereignisse button").forEach((b) => {
    const k = GRUPPEN[b.dataset.g].knoepfe[b.dataset.k];
    if (!k.stoerung) return;
    const aktiv = daten.stoerungen.includes(k.stoerung);
    b.classList.toggle("an", aktiv);
    b.textContent = aktiv ? k.an : k.aus;
  });
}

// ---- Bedienpult ------------------------------------------------------------------------------------------

document.getElementById("pult-remote").addEventListener("click", () => senden("ereignis?name=remote"));
document.getElementById("pult-local").addEventListener("click", () => senden("ereignis?name=local"));
document.getElementById("pult-quittieren").addEventListener("click", () => senden("ereignis?name=quittieren"));

function pultAktualisieren(m) {
  document.getElementById("pult-remote").classList.toggle("gewaehlt", !m.local);
  document.getElementById("pult-local").classList.toggle("gewaehlt", m.local);
  const frei = m.local && !an("OUT_Status.bSummenalarm") && m.neustartRestS <= 0;
  document.querySelectorAll(".tipptaste").forEach((b) => {
    b.disabled = !frei;
    b.title = frei ? "gedrückt halten" : "nur im Local-Betrieb ohne Alarm";
  });
}

// Tipptasten: solange gedrückt alle 150 ms senden; der Simulator stoppt 0,5 s nach dem letzten Signal (Totmann)
document.querySelectorAll(".tipptaste").forEach((b) => {
  let takt = null;
  const los = (e) => {
    if (b.disabled) return;
    e.preventDefault();
    b.setPointerCapture?.(e.pointerId);
    b.classList.add("gedrueckt");
    const schicken = () => senden(`tippen?achse=${b.dataset.achse}&richtung=${b.dataset.richtung}`);
    schicken();
    clearInterval(takt);
    takt = setInterval(schicken, 150);
  };
  const halt = () => {
    clearInterval(takt);
    takt = null;
    b.classList.remove("gedrueckt");
  };
  b.addEventListener("pointerdown", los);
  for (const ereignis of ["pointerup", "pointercancel", "lostpointercapture", "pointerleave"]) b.addEventListener(ereignis, halt);
});

// ---- Klima -----------------------------------------------------------------------------------------------

const KLIMA_QUELLE = {
  temperaturOben: "OUT_IO.iTemperaturOben", temperaturUnten: "OUT_IO.iTemperaturUnten",
  feuchteOben: "OUT_IO.iLuftfeuchtigkeitOben", feuchteUnten: "OUT_IO.iLuftfeuchtigkeitUnten",
};

function klimaAktualisieren() {
  document.querySelectorAll("[data-klima]").forEach((feld) => {
    if (document.activeElement === feld) return;
    const v = wert(KLIMA_QUELLE[feld.dataset.klima]);
    if (v !== undefined) feld.value = (v / 10).toFixed(1);
  });
}

document.querySelectorAll("[data-klima]").forEach((feld) => {
  feld.addEventListener("change", () => {
    if (feld.value !== "") senden(`umgebung?${feld.dataset.klima}=${encodeURIComponent(feld.value)}`);
  });
});

// ---- Protokoll -------------------------------------------------------------------------------------------

let protokollStand = "";

function protokollAktualisieren() {
  const p = daten.protokoll;
  const stand = p.length + ":" + (p.length ? p[p.length - 1].zeit + p[p.length - 1].variable : "");
  if (stand === protokollStand) return;
  protokollStand = stand;
  const ziel = document.getElementById("protokoll");
  if (!p.length) {
    ziel.innerHTML = '<tr><td colspan="4" class="leise">noch keine</td></tr>';
    return;
  }
  ziel.innerHTML = p.slice().reverse().map((e) => {
    const t = new Date(e.zeit);
    const zeit = t.toLocaleTimeString("de-AT") + "." + String(t.getMilliseconds()).padStart(3, "0");
    let w = String(e.wert);
    if (typeof e.wert === "boolean") w = e.wert ? "1" : "0";
    else if (/diPosition|iGeschwindigkeit/.test(e.variable)) w = e.wert + " (" + (e.wert / 100).toLocaleString("de-AT") + ")";
    const von = e.vonSps ? "SPS (setzt zurück = Quittung)" : "Gateway";
    return `<tr class="${e.vonSps ? "von-sps" : ""}"><td>${zeit}</td><td class="code">${e.variable}</td><td class="code">${w}</td><td>${von}</td></tr>`;
  }).join("");
}
