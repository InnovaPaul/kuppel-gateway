# Projektstand Kuppel-Gateway

> **Für jede Sitzung (Terminal oder App):** Diese Datei zu Beginn lesen. Nach jedem abgeschlossenen Schritt,
> jeder Entscheidung und vor jedem Commit nachführen: „Aktueller Stand“, „Nächste Schritte“, „Entscheidungen“
> und „Offene Fragen“. Kurz halten, Erledigtes ins Protokoll unten verschieben. Datum im Format JJJJ-MM-TT.

**Zuletzt aktualisiert:** 2026-12-22

## Aktueller Stand
- **Phase 1 (Projektgerüst) abgeschlossen** und auf GitHub (`main`).
  - Gradle mit Java 21, Versionskatalog `gradle/libs.versions.toml`, Fat-JAR über Shadow
    (`build/libs/kuppel-gateway-<version>-all.jar`).
  - Paketstruktur nach CLAUDE.md angelegt; außer `config` sind die Pakete noch leer (nur `package-info.java`).
  - `config/gateway.yaml` mit Platzhaltern: Simulator-Endpunkt, `readOnly: true`, 57 NodeIds im Schema
    `ns=3;s="DB_Ascom"."Struktur"."Variable"` (ungeprüft), MQTT abgeschaltet.
  - `ConfigLoader`: Umgebungsvariablen `${NAME}` / `${NAME:-Standard}`, Prüfung aller Werte,
    unbekannte Schlüssel sind Fehler, Passwörter im Log maskiert.
  - Logback: Konsole + rollierende Datei (`LOG_DIR`, `LOG_LEVEL`).
  - `GatewayMain` lädt nur die Config und beendet sich – **noch keine Verbindung zur SPS**.
  - Tests: `ConfigLoaderTest`, 11 Tests, alle grün.

## Nächste Schritte (Vorschlag, Reihenfolge noch nicht bestätigt)
1. **SPS-Simulator in `sim/`**: OPC-UA-Server (Milo) mit denselben Variablen/NodeIds wie `gateway.yaml`,
   Livebit toggelt, einfache Bewegungslogik (Drehen, Shutter). Voraussetzung für alles Weitere (Regel 5).
2. **`plc`**: OPC-UA-Client – Verbindung, Reconnect, Abos, Status-Cache, Schreiben mit Nur-Lese-Sperre,
   Livebit-Überwachung. Interface für `dome`.
   **Danach: einfache Statusseite** (Weboberfläche, nur lesen) als Hilfe beim Entwickeln gegen den Simulator.
3. **`dome`**: Kuppel-Logik und Einheiten (° x 100 usw.), ShutterStatus-Ableitung, sichere Fehlerzustände.
4. **`alpaca`**: Dome/0, Switch/0, Management-API (keine Discovery). Vorher Fehlerfälle aus
   https://ascom-standards.org/newdocs/dome.html auswerten (siehe `docs/ALPACA-REFERENZ.md`).
5. **`api` + Weboberfläche**: eigene REST-API (Status, Steuerung, Licht, Lüfter, Heizung usw.) und Steuerung
   in der Weboberfläche (später auch Grundlage der Kunden-Webseite).
6. **`events` + `mqtt`**: CommandEvent-Verteiler, asynchroner MQTT-Sender.
7. ConformU-Prüfung, Alpyca-Testskripte, systemd-Unit in `scripts/`.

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

## Offene Fragen (an Kunde/SPS-Seite – nicht raten)
- NodeIds des DB_Ascom (Namespace-Index, genaue Namen, z. B. mit `/` in `bDrehantriebNullen/Referenzieren`)
- Handshake: Wer setzt Startbits zurück, wann?
- Shutter offen/zu: Endschalter oder Positionswert?
- Park-Position vorhanden?
- Gateway-Livebit an die SPS und Verhalten bei Ausfall
- Demo-Modus: Befehl oder Rückmeldung? Digitalausgänge 1–8 noch nötig?
- OPC-UA-Sicherheit (Policy, Benutzer, Zertifikate)
- MQTT-Broker und Topic-Format
- Eigene REST-API: Pfade/Format, Absicherung (Login?) – klären, wenn die Kunden-Webseite ansteht
- Weboberfläche: eigener Port oder derselbe wie Alpaca? Login/Rollen (Service, Kunde) – wann? Soll Steuern über
  die Weboberfläche per Config abschaltbar sein (zusätzlich zu `plc.readOnly`)?
- Inhalt der Kick-off-Mail (`docs/KickOff Ascom.msg`) ist noch nicht ausgewertet (Outlook-Format, nur lokal).

## Hinweise für die Entwicklung
- Versionen (Stand 2026-12-18): Milo 1.2.0, Javalin 7.3.0, Paho 1.2.5, Jackson 2.23.1, Logback 1.6.10.
  Milo 1.x und Javalin 7 haben eine andere API als viele ältere Beispiele im Netz (Milo 0.6, Javalin 5/6).
- Git-Identität und GitHub-Anmeldung sind eingerichtet; `git push` geht auf `origin/main`.

## Protokoll
- 2026-12-18: Phase 1 umgesetzt (Commit `7587bcd`), `docs/` ohne Mail eingecheckt (`8b2b84f`),
  nach GitHub gepusht, Branch `master` → `main` umbenannt, `STAND.md` angelegt.
- 2026-12-18: Discovery gestrichen, `alpaca.bindAddress` in die Config aufgenommen (11 Tests grün).
- 2026-12-18: Alpaca-API und alpyca ausgewertet → `docs/ALPACA-REFERENZ.md`; Entscheidung Switch/0 + eigene API.
- 2026-12-22: Entscheidung Weboberfläche (IPC ohne Bildschirm, vorerst ohne Login, Statusseite früh).
