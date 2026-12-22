# Projektstand Kuppel-Gateway

> **Für jede Sitzung (Terminal oder App):** Diese Datei zu Beginn lesen. Nach jedem abgeschlossenen Schritt,
> jeder Entscheidung und vor jedem Commit nachführen: „Aktueller Stand“, „Nächste Schritte“, „Entscheidungen“
> und „Offene Fragen“. Kurz halten, Erledigtes ins Protokoll unten verschieben. Datum im Format JJJJ-MM-TT.

**Zuletzt aktualisiert:** 2026-12-22

## Aktueller Stand
- **Phase 1 (Projektgerüst) abgeschlossen** und auf GitHub (`main`).
  - Gradle mit Java 21, Versionskatalog `gradle/libs.versions.toml`, Fat-JAR über Shadow
    (`build/libs/kuppel-gateway-<version>-all.jar`).
  - Paketstruktur nach CLAUDE.md angelegt; `config`, `plc`, `http`, `dome` und ein Teil von `api` sind umgesetzt.
  - `config/gateway.yaml` mit Platzhaltern: Simulator-Endpunkt, `readOnly: true`, 57 NodeIds im Schema
    `ns=3;s="DB_Ascom"."Struktur"."Variable"` (ungeprüft), MQTT abgeschaltet.
  - `ConfigLoader`: Umgebungsvariablen `${NAME}` / `${NAME:-Standard}`, Prüfung aller Werte,
    unbekannte Schlüssel sind Fehler, Passwörter im Log maskiert.
  - Logback: Konsole + rollierende Datei (`LOG_DIR`, `LOG_LEVEL`).
  - `GatewayMain` lädt die Config, hält die SPS-Verbindung, startet den HTTP-Server mit der Statusseite; läuft bis Strg+C.
  - Tests: `ConfigLoaderTest`, 14 Tests, alle grün. Fehlermeldungen nennen den Pfad des falschen Schlüssels.
- **SPS-Anbindung (`plc`) fertig** – Interface `Sps` (für `dome`), Umsetzung `MiloSps`.
  - Zustände: GETRENNT → VERBINDET (Sitzung steht, Werte gelesen) → VERBUNDEN (erst nach einem **echten**
    Livebit-Wechsel) bzw. LIVEBIT_AUSGEFALLEN (Livebit > `plc.livebitTimeoutMs` unverändert). Nur VERBUNDEN = gültig.
  - Erstverbindung mit Wiederholung alle `plc.reconnectDelayMs`, danach verbindet Milo neu; nach jeder Verbindung
    alle Werte lesen + frisches Abonnement (`plc.samplingIntervalMs`). Verbindungsverlust: Werte sofort verworfen.
  - `SpsAbbild`: unveränderliche Momentaufnahme mit `gueltig()`; `SpsBeobachter` für Wert-/Zustandsänderungen.
  - Schreiben (`schreiben`, `schreibenNacheinander`): nur `IN_*`, nur bei VERBUNDEN, nie bei `readOnly`, strenge
    Typprüfung ohne Abschneiden (`VariablenTyp.wandelnStreng`), seriell, keine Wiederholung, jedes Ergebnis geloggt.
  - Gateway-Livebit an die SPS vorbereitet (`plc.gatewayLivebit`, Standard aus, nie im Nur-Lese-Modus).
  - Tests: `MiloSpsTest` (8, gegen den Simulator im selben Prozess), alle grün. Ende-zu-Ende geprüft:
    Gateway-JAR gegen Simulator-JAR auf Port 4840 → VERBUNDEN in < 0,5 s nach dem Abonnement.
- **Statusseite (Weboberfläche, nur lesen) fertig** – `http://<IPC>:11111/` (am Entwicklungsrechner `http://localhost:11111/`).
  - Ein HTTP-Server (Javalin, Paket `http`) für alles auf `alpaca.bindAddress`/`alpaca.httpPort`; Module melden ihre
    Routen an (`HttpModul`). Weboberfläche unter `/`, eigene API unter `/orbyx/v1/...`, später Alpaca unter `/api/v1/...`.
  - `api.StatusApi`: `GET /orbyx/v1/status` (JSON: `gateway`, `sps`, `kuppel` = umgerechnete Werte aus `dome`,
    `werte` = Rohwerte) und `GET /orbyx/v1/status/stream` (Server-Sent Events, Änderungen gebündelt alle 250 ms,
    `ping` alle 5 s). Keine Zugangsdaten in den Antworten. Seite zeigt auch Shutter-Status und Home-Position.
  - Seite: reines HTML/CSS/JS ohne Framework und ohne Internet, im JAR. Kacheln Sicherheit, Betrieb, Drehen (mit
    Kompass), Shutter, Licht & Geräte, Klima; aufklappbare Tabelle aller 57 Rohwerte (Änderungen blitzen auf).
    Ungültige Werte werden ausgegraut, „Gateway nicht erreichbar“ nach 12 s ohne Nachricht. Dunkles Design.
  - Tests: `StatusApiTest` (5, mit `FakeSps` ohne OPC UA). Ende-zu-Ende geprüft: Simulator + Gateway, Stream liefert
    live, nach Simulator-Ende sofort GETRENNT; Seite im Browser ohne JS-Fehler.
- **Kuppel-Logik (`dome`) fertig** – `Kuppel` ist die einzige Stelle für Status und Befehle (Alpaca, API, Web).
  - Status `KuppelStatus` in echten Einheiten (Azimut 0–360°, Shutter °, °/s, °C, %; unbekannt = `null`), Slewing,
    AtHome (referenziert + steht + Home-Azimut ± Toleranz), `ShutterStatus` 0–4 (offen/zu über Winkel ± Toleranz,
    öffnet/schließt aus letztem Befehl bzw. Positionsänderung, sonst Fehler).
  - Befehle: SlewToAzimuth, AbortSlew, FindHome, OpenShutter, CloseShutter, Reset, Local/Remote anwählen,
    Licht (4×)/Lüfter/Heizung schalten. Ergebnis `BefehlErgebnis` (ausgeführt/abgelehnt/Fehler, Fehlerart passend zu
    Alpaca, Grund, was geschrieben wurde); `BefehlBeobachter` bekommt jeden Befehl (Haken für CommandEvent/MQTT).
  - Prüfungen: Nur-Lese-Modus, Verbindung, Wertebereich, Not-Halt, Summenalarm, Luke, Remote, Bereit, Wetter
    (Öffnen). Unbekannt = nicht in Ordnung. Abgelehnt = nichts geschrieben. AbortSlew nie durch Freigaben gesperrt.
  - Handshake: Startbit muss vorher 0 sein; Sollwerte, dann Startbit; Quittung abwarten. Ohne Quittung: Startbit
    zurücknehmen (0 schreiben), Fehler melden, nie wiederholen. Geräte: erfolgreich erst mit passender Rückmeldung.
  - Befohlene Bewegung gilt sofort als laufend (Slewing bzw. öffnet/schließt), bis die SPS sie meldet – höchstens
    `dome.befehle.bewegungsstartMs`, nur solange das Ziel nicht erreicht ist und kein Not-Halt/Alarm ansteht
    (Alpaca verlangt das direkt nach dem Befehl).
  - Alles Unsichere in `dome:` der Config (siehe Entscheidungen 2026-12-22).
  - Tests: `KuppelTest` (27, mit `FakeSps`) und `KuppelSimulatorTest` (5, Ende zu Ende über OPC UA: Drehen, Shutter,
    Not-Halt während der Fahrt ohne Wiederanlauf nach Reset, Local-Betrieb, Stopp). Alle grün.
- **Alpaca (`alpaca`) fertig, ConformU Dome/0 bestanden** – auf demselben Port wie die Weboberfläche (11111).
  - `AlpacaServer` (HttpModul): `/api/v1/{typ}/{nr}/{methode}` (GET/PUT), Management (`apiversions`, `description`,
    `configureddevices`, UniqueID stabil aus Servername + Standort). Parameter ohne Groß-/Kleinschreibung,
    ClientTransactionID-Echo, fortlaufende ServerTransactionID. Unverständliche Anfrage → 400, unerwartet → 500.
  - Aufbau nach alpyca: `AlpacaGeraet` (gemeinsame Methoden), `DomeGeraet`, `SwitchGeraet`, `AlpacaFehler` mit Nummer.
    Ergebnis aus `dome` → 0x407 NotConnected / 0x401 InvalidValue / 0x40B InvalidOperation / 0x500 SPS-Fehler.
  - Connected = vom Client gewünscht UND SPS-Verbindung gültig; sonst NotConnected statt veralteter Werte.
  - Dome/0: SlewToAzimuth, AbortSlew, FindHome, Open/CloseShutter, Azimuth, Slewing, AtHome, ShutterStatus,
    DeviceState. Nicht unterstützt (Can… = false, 0x400): Park/SetPark/AtPark, Altitude, Sync, Slaved (lesen = false).
  - Switch/0 (11): 0–5 Licht Kuppel weiß/rot, Licht Container weiß/rot, Lüfter, Heizung; 6 Remote-Betrieb
    (schreibbar nur mit `remoteAnwaehlenErlaubt`); 7–10 Temperatur oben/unten, Feuchte oben/unten (nur lesen).
    Kein Async (CanAsync = false), SetSwitchName → 0x400. SetSwitchValue rundet auf den nächsten Schritt (0/1-Schalter: ab 0,5 ein),
    außerhalb von Min/Max → InvalidValue.
  - Tests: `AlpacaServerTest` (11, über HTTP mit `FakeSps`). Ende zu Ende mit curl gegen Simulator geprüft
    (Drehen auf 90°, Shutter öffnen, Licht, Temperatur, DeviceState, Absender im Log).
  - **ConformU 4.6 Dome/0 gegen den Simulator: keine Fehler, Warnungen oder Issues**, alle Antwortzeiten im Ziel
    (2026-12-22). Switch/0: keine Fehler; 18 Issues, weil SetSwitchValue Zwischenwerte (0,25 …) ablehnte statt auf
    den nächsten Schritt zu runden – behoben, Wiederholung von ConformU Switch/0 steht aus.
  - **ConformU** (Windows): Gateway mit `plc.readOnly: false` gegen den Simulator starten. Gerät von Hand eintragen
    (Discovery findet absichtlich nichts): Alpaca, `127.0.0.1`, Port `11111`, Gerätenummer 0, Alpaca-Version 1.
    In den Einstellungen Shutter-Tests (`DomeOpenShutter`) bzw. Switch-Schalten (`SwitchEnableSet`) einschalten –
    nur gegen den Simulator, nie an der echten Anlage ohne Aufsicht.
- **SPS-Simulator (`sim/`) fertig** – Gradle-Teilprojekt, eigenes JAR `kuppel-sim-<version>-all.jar`.
  - OPC-UA-Server auf `opc.tcp://localhost:4840`, ohne Security, anonym. Namespace-Index 3, URI wie S7-1500
    (`http://www.siemens.com/simatic-s7-opcua`). Liest die 57 NodeIds aus `config/gateway.yaml`;
    Datentyp aus dem Präfix (b=Bool, i=Int16, di=Int32, w=UInt16). `IN_*` schreibbar, `OUT_*` nur lesbar.
  - Kuppelmodell (`KuppelModell`, ohne OPC UA testbar): Livebit 1 s, Drehen (kürzester Weg über 0°),
    Shutter (Grenzen), Referenzieren, Stopp, Local/Remote, Rückmeldungen Licht/Lüfter/Heizung, Temperatur/Feuchte.
  - Sicherheit: Not-Halt, offene Luke, Summenalarm oder blockierter Antrieb stoppen sofort; Alarm bleibt bis
    `bReset` (nur wenn Ursache weg). Abgelehnte Befehle werden nicht quittiert. Kein Wiederanlauf nach Reset.
  - Umschaltbar in `sim/sim.yaml`: Handshake (SPS/Gateway setzt zurück), Auslösung (Flanke/Zustand),
    Shutter (Startbefehl/Tippbetrieb), Geschwindigkeiten, Grenzen, Zeitfaktor.
  - Störungsschalter im OPC-UA-Ordner `Simulator`: NotHaltAusgeloest, SicherheitslukeOffen, Summenalarm,
    AntriebBlockiert (nur Drehantrieb), ShutterKlemmt, WetterstationNichtOk, LivebitEingefroren.
  - Alarm-/Warnword-Bits sind eine Simulator-eigene Belegung (Bit 0 Not-Halt, 1 Luke, 2 Summenalarm,
    3 Drehantrieb blockiert, 4 Shutter klemmt; Warnung Bit 0 Wetter) – die echte Belegung ist offen.
  - **Webseite des Simulators** `http://localhost:8081/` (`web:` in `sim/sim.yaml`, JDK-HTTP-Server, kein Teil
    des Gateways): Kuppel live von der Seite (nach Foto: Kugel auf Container, Shutter fährt über den Zenit, Licht im
    Spalt, Container-Licht, Lüfter, Heizung) und von oben (Soll vom Gateway, Home, Blickrichtung), Zustand der SPS,
    Befehlsprotokoll `IN_*` mit Quittung. Knöpfe für Störungen und Ereignisse: SPS-Neustart (5 s, danach nicht
    referenziert), Referenz verloren, Wetter-/Klimaszenarien, **Bedienpult vor Ort** (Schlüsselschalter
    Local/Remote, Quittieren, Tipptasten Drehen/Shutter nur Local ohne Alarm, Totmann 0,5 s).
    Die Seite schreibt nie in `IN_*` – nur, was vor Ort passieren kann. Ersetzt UaExpert für Störungen.
  - Tests: `KuppelModellTest` (30), `SpsSimulatorTest` (6, echtes OPC UA mit Milo-Client), `SimWebTest` (5), alle grün.

## Nächste Schritte (Vorschlag, Reihenfolge noch nicht bestätigt)
1. **ConformU** gegen Switch/0 laufen lassen (Entwickler, Windows) und Befunde beheben. Danach Gateway-Verhalten mit den
   Ereignisknöpfen des Simulators durchspielen (Neustart, Local, Klemmen, Livebit).
2. **`api` + Weboberfläche**: eigene REST-API (Steuerung, Licht, Lüfter, Heizung usw.) und Steuerung
   in der Weboberfläche (später auch Grundlage der Kunden-Webseite).
3. **`events` + `mqtt`**: CommandEvent-Verteiler (hängt an `BefehlBeobachter`), asynchroner MQTT-Sender.
4. Alpyca-Testskripte, systemd-Unit in `scripts/`.

## Entscheidungen
- 2026-12-18: Hauptbranch heißt `main` (GitHub: InnovaPaul/kuppel-gateway, `master` gelöscht).
- 2026-12-18: `.idea/` wird nicht versioniert; IntelliJ erzeugt es aus Gradle.
- 2026-12-18: `docs/*.msg` (Mails) bleiben lokal; Excel-Listen und Aufbau-Skizze sind im Repo.
- 2026-12-18: Fat-JAR über Shadow-Plugin; Service-Dateien werden zusammengeführt
  (`duplicatesStrategy = INCLUDE` + `mergeServiceFiles()`), sonst fehlen Jetty-/Milo-Services zur Laufzeit.
- 2026-12-18: JUnit 5 (5.14.x) statt der von IntelliJ vorgeschlagenen JUnit 6, wie in CLAUDE.md vorgegeben.
- 2026-12-18: Fehlt `plc.readOnly` in der Config, gilt `true`. Unbekannte Config-Schlüssel sind ein Fehler.
- 2026-12-18: Die vier vermutlich falsch kopierten `IN_Steuerung`-Variablen stehen nicht in `gateway.yaml`.
- 2026-12-18: **Keine Alpaca-Discovery.** IP und Port werden beim Kunden einmalig fest in der Teleskopsoftware
  eingetragen. Paket `discovery` entfernt; Config hat `alpaca.bindAddress` (Standard `0.0.0.0`) und `alpaca.httpPort`.
- 2026-12-18: Kuppelspezifisches (Licht, Lüfter, Heizung, Local/Remote) gibt es **zweimal**: als Alpaca **Switch/0**
  (für Astronomieprogramme) und über eine **eigene REST-API** (Paket `api`, später Kunden-Webseite). Beide nutzen
  dieselbe Logik in `dome`.
- 2026-12-18: Aufbau des Alpaca-Codes nach Vorbild alpyca (Basisklasse + Gerät, Exceptions mit Fehlernummer).
  Zusammenfassung der API in `docs/ALPACA-REFERENZ.md`.
- 2026-12-22: **Weboberfläche** statt Desktop-Programm: das Gateway liefert sie selbst aus (`src/main/resources/web/`).
  Der IPC läuft **ohne Bildschirm**; bedient wird per Browser von einem anderen Rechner im Netz.
  Zuerst eine reine Statusseite (nach Schritt 2), Steuerung mit der eigenen API (Schritt 5).
  **Vorerst ohne Login** (nur in abgeschottetem Netz betreiben); Befehle laufen über `dome` mit allen Sicherheitsprüfungen.
- 2026-12-22: Simulator: Port 4840; Standard-Handshake „SPS setzt Startbits zurück, sobald sie den Befehl übernommen
  hat“ (Wechsel auf 0 = Quittung); Testwerte Shutter zu 0° / offen 90°, Drehen 3 °/s, Shutter 2 °/s.
- 2026-12-22: SPS gilt erst nach einem echten Livebit-Wechsel als VERBUNDEN; Grenze `plc.livebitTimeoutMs` = 3000.
  Gateway-Livebit an die SPS vorbereitet, aber standardmäßig aus, bis das Ausfallverhalten der SPS feststeht.
  Schreiben ist strikt seriell (je Wert eine Anfrage), damit „erst Sollwert, dann Startbit“ garantiert ist.
- 2026-12-22: `VariablenTyp` liegt im Gateway (`plc`), der Simulator nutzt dieselbe Klasse.
  Gateway-Tests hängen vom Simulator ab (`testImplementation(project(":sim"))`).
- 2026-12-22: **Ein Port für alles** (`alpaca.httpPort`, 11111): Alpaca, eigene API und Weboberfläche. Eigene API unter
  `/orbyx/v1/...`, damit sie nie mit Alpaca-Pfaden kollidiert. Live-Werte per Server-Sent Events (einfacher als
  WebSocket, Browser verbindet selbst neu). Weboberfläche ohne externe Dateien (CDN), dunkel, vorerst nur Deutsch.
  Roter Nachtmodus wieder entfernt (nicht gewünscht).
- 2026-12-22: **Grundsatz: Unsicheres in die Config** (CLAUDE.md Regel 10). Alles, was an der echten Anlage noch
  nicht feststeht, ist in `config/gateway.yaml` einstellbar; fehlt ein Schalter, gilt der sichere Wert.
  Damit sind die Plan-Fragen zu `dome` als Schalter in `dome.freigaben` gelöst (eingestellt wie vorgeschlagen):
  Bewegung nur bei Remote (`bewegungNurRemote: true`), Licht/Lüfter/Heizung auch im Local-Betrieb
  (`geraeteNurRemote: false`), Öffnen nur bei Wetter OK (Schließen immer), Drehen und Shutter bei offener
  Sicherheitsluke gesperrt (`drehenBeiOffenerLuke`/`shutterBeiOffenerLuke: false`, Klärung offen),
  Remote-Anwählen durch das Gateway gesperrt (`remoteAnwaehlenErlaubt: false`). Ebenfalls einstellbar: wer Startbits
  zurücksetzt (`sps`/`gateway`), Quittungszeit, Geräte-Schaltart (`zustand`/`umschalten`), Shutter-Winkel und
  -Toleranz, Zwischenstellung (`fehler`/`offen`), Home-Azimut, Drehgeschwindigkeit.
- 2026-12-22: Nicht unterstützt: Shutter im **Tippbetrieb**. Dabei müsste das Gateway das Bit während der ganzen
  Fahrt halten – fällt das Gateway aus, fährt die Kuppel weiter. Erst mit Gateway-Livebit und Ausfallverhalten der SPS.
- 2026-12-22: Alpaca-`Connected` = vom Client gewünscht UND SPS-Verbindung gültig (ein gemeinsamer Zustand für alle
  Clients). Fällt die SPS aus, meldet Alpaca „nicht verbunden“ statt veralteter Werte. UniqueID der Geräte wird aus
  `alpaca.serverName` + `alpaca.location` abgeleitet (ändert sich, wenn diese geändert werden).
- 2026-12-22: Ohne Quittung nimmt das Gateway das Startbit zurück (schreibt 0). Sonst könnte eine SPS mit
  Zustands-Auslösung den Befehl später unerwartet ausführen (z. B. nach einem Reset). Das ist kein Wiederholen.

## Offene Fragen (an Kunde/SPS-Seite – nicht raten)
- **Quittieren aus der Ferne nach Not-Halt** erlaubt? (Viele Anlagen verlangen Quittieren vor Ort.) Vorschlag:
  Config-Schalter `dome.freigaben.resetAusDerFerne`, Standard aus. Derzeit ruft keine Schnittstelle `Kuppel.reset()`
  auf – quittieren geht nur am Simulator-Pult. Kommt mit der eigenen API (`/orbyx/v1/reset`) bzw. Alpaca `Action`.
- Shutter-Öffnungswinkel: geht er wirklich nur ~90° auf (Annahme `offenGrad: 90`) oder über den Zenit? Klärt der Entwickler.
- NodeIds des DB_Ascom (Namespace-Index, genaue Namen, z. B. mit `/` in `bDrehantriebNullen/Referenzieren`)
- Handshake: Annahme „SPS setzt zurück“ (festgelegt 2026-12-22) – von der SPS-Seite bestätigen lassen.
- Reagiert die SPS auf die steigende Flanke oder auf den Zustand 1? (Bei „Zustand“ + Bit bleibt stehen fährt die
  Kuppel nach einem Reset wieder los – Test `zustandsAusloesungFaehrtNachResetWiederLos`.)
- `bShutter_open`/`bShutter_close`: Startbefehl oder Tippbetrieb? (Excel: „0=keine Bewegung, 1=öffnen“)
  Das Gateway unterstützt derzeit nur Startbefehl.
- Darf bei offener Sicherheitsluke gedreht bzw. der Shutter gefahren werden? (Config: gesperrt)
- Licht/Lüfter/Heizung: Bit = Zustand oder Impuls zum Umschalten? (`...EinAus` klingt nach Umschalten; Config: zustand)
- Wird `IN_SollwerteDrehen.iGeschwindigkeitDrehen` von der SPS ausgewertet? (Config schreibt 3 °/s vor jedem Start)
- Shutter-Winkel offen/zu und Geschwindigkeiten der echten Anlage (Simulator nutzt Testwerte).
- Belegung von wAlarmword/wWarnword.
- Shutter offen/zu: Endschalter oder Positionswert?
- Park-Position vorhanden?
- Gateway-Livebit an die SPS und Verhalten bei Ausfall
- Demo-Modus: Befehl oder Rückmeldung? Digitalausgänge 1–8 noch nötig?
- OPC-UA-Sicherheit (Policy, Benutzer, Zertifikate)
- MQTT-Broker und Topic-Format
- Eigene REST-API: Pfade/Format, Absicherung (Login?) – klären, wenn die Kunden-Webseite ansteht
- Weboberfläche: Login/Rollen (Service, Kunde) – wann? Soll Steuern über
  die Weboberfläche per Config abschaltbar sein (zusätzlich zu `plc.readOnly`)?
- OPC-UA-Client zum Ansehen der echten SPS (z. B. UaExpert, braucht Registrierung): mit dem Kollegen nach dem
  Betriebsurlaub klären. Für die Entwicklung reichen Statusseite und Simulator.
- Inhalt der Kick-off-Mail (`docs/KickOff Ascom.msg`) ist noch nicht ausgewertet (Outlook-Format, nur lokal).

## Hinweise für die Entwicklung
- Versionen (Stand 2026-12-18): Milo 1.2.0, Javalin 7.3.0, Paho 1.2.5, Jackson 2.23.1, Logback 1.6.10.
  Milo 1.x und Javalin 7 haben eine andere API als viele ältere Beispiele im Netz (Milo 0.6, Javalin 5/6).
- Javalin 7 bedient SSE nur bei `Accept: text/event-stream` (Browser-EventSource schickt das; curl/Tests müssen
  den Header setzen: `curl -N -H "Accept: text/event-stream" http://localhost:11111/orbyx/v1/status/stream`).
- Simulator: Ist Port 4840 schon belegt (z. B. ein zweiter Simulator läuft), meldet Milo nur eine Warnung
  „Failed to bind“ und der Simulator läuft ohne Endpunkt weiter – Verbesserung offen (dann mit Fehler beenden).
- **Kuppel per curl steuern** (Simulator + Gateway laufen, `plc.readOnly: false` nur lokal): zuerst
  `curl -X PUT -d "Connected=true" http://localhost:11111/api/v1/dome/0/connected`, dann z. B.
  `curl -X PUT -d "Azimuth=180" http://localhost:11111/api/v1/dome/0/slewtoazimuth`, Switch: `-d "Id=1&State=true"`
  an `/api/v1/switch/0/setswitch`. In PowerShell `curl.exe` schreiben (`curl` ist dort Invoke-WebRequest).
- `plc.readOnly: false` nie committen: `ConfigLoaderTest.mitgelieferteGatewayYamlIstGueltigUndSicher` wird dann
  absichtlich rot.
- ConformU (Windows): Einstellungen in `%LOCALAPPDATA%\conform\conform.settings` (Gerät von Hand, Discovery aus,
  `DomeOpenShutter` und `SwitchEnableSet` an – nur für den Simulator). Sicherungen: `conform.settings.bak`
  (Ursprung), `conform.settings.dome.bak` (Dome-Test). Vor Änderungen an der Datei ConformU schließen.
- Simulator-Seite: Edge im Headless-Modus bekommt den Datenstrom des JDK-Servers nicht (normale Browser schon);
  die Seite fragt dann selbst `/zustand` ab („Simulator live (Abfrage)“).
- Beobachtet: Direkt nach dem Start von Simulator + Gateway waren die ersten Befehle teils langsam (6–30 s) oder
  kamen vor der SPS-Verbindung an; danach ca. 0,2 s pro Schaltbefehl. Ursache nicht untersucht.
- Git-Identität und GitHub-Anmeldung sind eingerichtet; `git push` geht auf `origin/main`.

## Protokoll
- 2026-12-18: Phase 1 umgesetzt (Commit `7587bcd`), `docs/` ohne Mail eingecheckt (`8b2b84f`),
  nach GitHub gepusht, Branch `master` → `main` umbenannt, `STAND.md` angelegt.
- 2026-12-18: Discovery gestrichen, `alpaca.bindAddress` in die Config aufgenommen (11 Tests grün).
- 2026-12-18: Alpaca-API und alpyca ausgewertet → `docs/ALPACA-REFERENZ.md`; Entscheidung Switch/0 + eigene API.
- 2026-12-22: Entscheidung Weboberfläche (IPC ohne Bildschirm, vorerst ohne Login, Statusseite früh).
- 2026-12-22: SPS-Simulator umgesetzt (29 Tests grün, Gateway 11 Tests grün).
- 2026-12-22: SPS-Anbindung `plc` umgesetzt (48 Tests grün). Fehler gefunden und behoben: der erste gelesene
  Livebit-Wert zählte als Wechsel (SPS wäre ohne Lebenszeichen als VERBUNDEN gegolten); Test `ohneLivebitWechselNieVerbunden`.
- 2026-12-22: Statusseite umgesetzt (53 Tests grün). Entscheidungen zu den Plan-Fragen: ein Port, vorerst nur Deutsch;
  Nachtmodus danach wieder entfernt.
- 2026-12-22: Kuppel-Logik `dome` umgesetzt (87 Tests grün, davon 5 Ende zu Ende gegen den Simulator).
  Nebenbei: `MiloSps` meldet beim regulären Beenden nicht mehr fälschlich „Sitzung verloren“.
- 2026-12-22: Alpaca Dome/0, Switch/0 und Management umgesetzt (99 Tests grün). `dome` meldet Bewegungen jetzt
  sofort nach dem Befehl (neu: `dome.befehle.bewegungsstartMs`). Offene Fragen bleiben für später.
- 2026-12-22: ConformU Dome/0 ohne Befund. Statusseite: Drehen-Kachel neu aufgeteilt (Kompass kleiner neben dem
  Azimut, Werte darunter – passte vorher nicht in die Kachel), Kompassnadel nimmt über Nord den kurzen Weg,
  Plakette „Nur-Lese-Modus“ wird wieder korrekt ausgeblendet (`[hidden]` galt nicht bei eigener `display`-Regel).
- 2026-12-22: Simulator-Webseite (Port 8081) mit Kuppel-Ansicht, Ereignisknöpfen und Bedienpult vor Ort.
  Neu im Modell: Störung ShutterKlemmt (AntriebBlockiert betrifft nur noch den Drehantrieb), SPS-Neustart,
  Referenz verloren, Klima änderbar, Local/Remote/Quittieren/Tippen vor Ort.
- 2026-12-22: ConformU Switch/0 ohne Fehler; 18 Issues (Zwischenwerte bei SetSwitchValue) behoben, Wiederholung
  steht aus. Hinweise zu curl, ConformU-Einstellungen und Fern-Quittieren in STAND.md nachgetragen.
