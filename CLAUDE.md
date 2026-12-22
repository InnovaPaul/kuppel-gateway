# Orbyx Kuppel-Gateway

## Ziel
Das Gateway macht unsere Sternwarten-Kuppel für jede Teleskopsoftware als **ASCOM-Alpaca-Gerät** ansprechbar.
Es übersetzt Alpaca-Befehle (HTTP/JSON) per **OPC UA** in Variablen der Kuppel-SPS (Siemens S7-1500) und meldet
den Status zurück. Bisher war die Kuppel nur per CAN-Bus mit ASA-Teleskopen nutzbar; das Gateway macht sie
unabhängig vom Teleskop verkaufbar.

```
Teleskopsoftware (Alpaca-Client) --HTTP--> Gateway (dieses Programm) --OPC UA--> SPS S7-1500 --> Kuppel
Browser (Weboberfläche)          --HTTP--/        \--MQTT--> MQTT-Broker (Protokoll aller Befehle)
```
Das Gateway läuft auf einem IPC **ohne Bildschirm** als systemd-Dienst. Bedient und beobachtet wird es über eine
**Weboberfläche**, die das Gateway selbst ausliefert (Browser auf einem anderen Rechner im Netz).

## Technik
- Java 21, Gradle (Kotlin DSL, Wrapper), Paket `at.innovametall.orbyx`
- OPC UA Client: Eclipse Milo (Lizenz EPL 2.0, kommerziell nutzbar)
- REST-Server: Javalin (oder ein anderer leichter Server, nicht Spring Boot)
- MQTT: Eclipse Paho oder HiveMQ-Client
- Tests: JUnit 5
- Ziel-Laufzeit: Linux-Rechner (Gateway), als systemd-Dienst, ein einzelnes ausführbares JAR
- Entwicklung: Windows, IntelliJ IDEA

## Befehle
- Bauen: `.\gradlew.bat build` (Windows) bzw. `./gradlew build` (Linux)
- Tests: `.\gradlew.bat test` (Gateway und Simulator), nur Simulator: `.\gradlew.bat :sim:test`
- SPS-Simulator starten: `.\gradlew.bat :sim:run` oder `java -jar sim\build\libs\kuppel-sim-<version>-all.jar`
  (aus der Projektwurzel; Endpunkt `opc.tcp://localhost:4840`, Einstellungen in `sim/sim.yaml`). Webseite des
  Simulators: `http://localhost:8081/` (Kuppel-Ansicht, Störungen/Ereignisse, Bedienpult vor Ort)
- Gateway starten: `.\gradlew.bat run` (gegen den Simulator); Weboberfläche dann unter `http://localhost:11111/`,
  Alpaca (Dome/0, Switch/0) auf demselben Port, z. B. `curl http://localhost:11111/api/v1/dome/0/azimuth`
- Nach jeder Änderung Tests laufen lassen; nur mit grünen Tests committen.

## Projektstruktur (Ziel)
```
docs/                      Spezifikationen (Excel-Listen, Aufbau, Mail) – nur lesen; Ausnahmen: docs/STAND.md, docs/ALPACA-REFERENZ.md
docs/STAND.md              Projektstand: wo wir stehen, was als Nächstes kommt, Entscheidungen, offene Fragen
config/gateway.yaml        SPS-Adresse, NodeIds, Ports, MQTT – alles Konfigurierbare hier
src/main/java/at/innovametall/orbyx/
  alpaca/      REST-Server: Dome, Switch, Management-API (Alpaca API v1)
  api/         Eigene REST-API für Status, Steuerung und kuppelspezifische Funktionen (Licht, Lüfter, ...) –
               Grundlage der Weboberfläche
  http/        Gemeinsamer HTTP-Server (Javalin): Weboberfläche, eigene API (`/orbyx/v1`) und Alpaca auf einem Port
src/main/resources/web/    Weboberfläche (statische Dateien, im JAR enthalten, vom Gateway ausgeliefert)
  dome/        Kuppel-Logik: Befehle, Einheiten, Status – kennt weder HTTP noch OPC UA
  plc/         OPC-UA-Client (Milo): Verbindung, Reconnect, Abos (Subscriptions), Status-Cache, Schreiben
  events/      CommandEvent + Verteiler (jeder Befehl an die SPS läuft hier durch)
  mqtt/        MQTT-Sender, hängt am Verteiler, asynchron
  config/      Laden und Prüfen der Konfiguration
src/test/java/...
sim/           SPS-Simulator (Gradle-Teilprojekt): OPC-UA-Server (Milo) mit denselben Variablen/NodeIds wie der
               echte DB (liest config/gateway.yaml), Kuppelmodell, Störungsschalter. Nie Teil des Gateway-JARs.
scripts/       Alpyca-Testskripte, systemd-Unit
```

## Regeln (wichtig)
1. **Sicherheit vor Bequemlichkeit.** Am Ende hängt eine echte, schwere Kuppel. Bei Verbindungsverlust,
   unklarem Zustand oder Fehler: nichts bewegen, Fehler melden. Niemals Befehle "auf Verdacht" wiederholen.
2. **MQTT darf die Steuerung nie blockieren oder zum Absturz bringen.** Asynchron über Warteschlange,
   Broker-Ausfall wird nur geloggt.
3. **Keine festen Adressen, NodeIds, Ports oder Zugangsdaten im Code** – alles in `config/gateway.yaml`,
   Passwörter über Umgebungsvariablen.
4. **Nur-Lese-Modus** als Konfigurationsschalter (`plc.readOnly: true`): verweigert jedes Schreiben an die SPS.
5. **Nie direkt gegen die echte SPS entwickeln oder testen.** Entwicklung und automatische Tests nur gegen
   den Simulator in `sim/`. Tests an der echten Anlage führt der Entwickler selbst durch.
6. Die Schichten bleiben getrennt: `alpaca` und `api` sprechen nur mit `dome`, `dome` nur mit `plc` (über ein Interface),
   damit alles einzeln testbar ist.
7. Alpaca-Antworten strikt nach Spezifikation: `Value`, `ErrorNumber`, `ErrorMessage`, `ClientTransactionID`,
   `ServerTransactionID`. Nicht unterstützte Funktionen -> NotImplemented (0x400) + passende `Can...`-Eigenschaft false.
8. Arbeitsweise: kleine, überprüfbare Schritte. Bei größeren Aufgaben erst einen Plan zeigen.
9. **Projektstand in `docs/STAND.md`.** Zu Beginn jeder Sitzung lesen. Nach jedem abgeschlossenen Schritt, jeder
   Entscheidung und vor jedem Commit nachführen (Stand, nächste Schritte, Entscheidungen, offene Fragen) und mit
   committen – damit jede Sitzung (Terminal oder App) weiß, wo wir stehen.
10. **Unsicheres in die Config.** Werte und Verhalten, die an der echten Anlage noch nicht feststehen (Winkel,
   Toleranzen, Zeiten, Handshake, Freigaben ...), kommen in `config/gateway.yaml` statt in den Code – damit sie
   jederzeit von außen geändert werden können. Fehlt ein Schalter, gilt der **sichere** Wert.

## Alpaca-Geräte
Referenz: `docs/ALPACA-REFERENZ.md` (Zusammenfassung von https://ascom-standards.org/api/ – v. a. „Dome Specific
Methods“ – und der Struktur des Python-Clients alpyca https://ascom-standards.org/alpyca/alpacaclasses.html,
an der sich der Aufbau im Java-Code orientiert: Basisklasse für gemeinsame Methoden, Unterklasse je Gerät,
Exceptions mit fester Fehlernummer).

- **Dome/0**: Drehen (Azimut), Shutter, Home, Abort, Status. Ziel: ConformU ohne Fehler.
- **Switch/0**: Licht Kuppel weiß/rot, Licht Container weiß/rot, Lüfter, Heizung, Local/Remote.
  Temperatur/Luftfeuchtigkeit als Nur-Lese-Werte. Damit Astronomieprogramme (z. B. N.I.N.A.) das auch schalten können.
- **Eigene REST-API (`api/`)**: dieselben kuppelspezifischen Funktionen über eigene Methoden, später Grundlage einer
  Webseite für die Kunden. Switch/0 und eigene API nutzen dieselbe Logik in `dome` – keine doppelte Implementierung.
- `Action`/`SupportedActions` nur für Sonderfälle (z. B. Reset, Demo-Modus).
- **Weboberfläche** (über `api/`): Status live, Steuerung, Diagnose (SPS-Rohwerte, letzte Befehle, MQTT-Status,
  aktive Config). Zuerst eine reine Statusseite (nach der SPS-Anbindung), Steuerung später mit der eigenen API.
  Später auch Grundlage der Kunden-Webseite. **Vorerst ohne Login** – nur in einem abgeschotteten Netz betreiben;
  Login folgt. Befehle aus der Oberfläche laufen über `dome` mit denselben Sicherheitsprüfungen wie Alpaca-Befehle
  (Nur-Lese-Modus, Verbindung, Not-Halt usw.) und werden als CommandEvent protokolliert (`quelle: "web"`).
- **Keine Alpaca-Discovery** (kein UDP-Port 32227): IP und Port des Gateways werden beim Kunden einmalig fest in
  der Teleskopsoftware eingetragen. Lauschadresse und Port stehen in `config/gateway.yaml` (`alpaca.bindAddress`,
  `alpaca.httpPort`).

## SPS-Schnittstelle
Referenz: kleine Kuppel mit **einem** Shutter. Quellen: `docs/Schnittstellenbeschreibung ASA_Kuppel_2026_05_21.xlsx`
(CAN-Beschreibung) und `docs/Export DB_CAN[DB7].xlsx` (Struktur des heutigen DB_CAN = DB7).
Der künftige **DB_Ascom** soll dieselben Variablennamen haben (noch nicht final – NodeIds deshalb nur in der Config).

Strukturen im DB:
- `IN_Steuerung` (Gateway -> SPS): bLivebit, bBereit, bReset, bStartPositionierungDrehen, bStoppPositionierungDrehen,
  bStartPositionierungShutter, bStoppPositionierungDrehenShutter, bDrehantriebNullen/Referenzieren, bLüfterEin,
  bLichtKuppelWeißEinAus, bLichtKuppelRotEinAus, bLichtContainerWeißEinAus, bLichtContainerRotEinAus, bHeizungEin,
  bLocalBetriebAnwählen, bRemoteBetriebAnwählen (steigende Flanke), bDemoModeEinAus, bShutter_open, bShutter_close
- `IN_SollwerteDrehen`: diPositionDrehen (DInt, ° x 100), iGeschwindigkeitDrehen (Int, °/s x 100)
- `IN_SollwerteShutter`: diPositionShutter (DInt, ° x 100), iGeschwindigkeitShutter (Int, °/s x 100)
- `OUT_Status` (SPS -> Gateway): bLivebit, bBereit, bSummenalarm, bSummenwarnung, bDrehenBewegung, bDrehenInPosition,
  bShutterBewegung, bShutterInPosition, bDrehantriebGenullt/referenziert, bLüfterEin/Aus, bSicherheitsluke
  (0=offen), bNotHalt (0=ausgelöst), bWetterstation (0=nicht OK), Licht-Rückmeldungen, wAlarmword, wWarnword,
  bHeizungEin/Aus, bLocalBetriebAktiv, bRemoteBetriebAktiv
- `OUT_IstwerteDrehen`: diPositionDrehen (° x 100), iGeschwindigkeitDrehen, bDrehenBewegung, bDrehenInPosition
- `OUT_IstwerteShutter`: diPositionShutter (° x 100), iGeschwindigkeitShutter, bShutterBewegung, bShutterInPosition
- `OUT_IO`: iLuftfeuchtigkeitOben/Unten (% x 10), iTemperaturOben/Unten (°C x 10)

**Nicht verwenden** (vermutlich Kopierfehler im DB, Klärung offen): in `IN_Steuerung` die Variablen
bLichtContainerRot, bHeizungEin/Aus, bLocalBetriebAktiv, bRemoteBetriebAktiv.

## Zuordnung Alpaca -> SPS (vorläufig)
| Alpaca Dome | SPS |
|---|---|
| SlewToAzimuth(az) | IN_SollwerteDrehen.diPositionDrehen = round(az*100), dann bStartPositionierungDrehen |
| AbortSlew | bStoppPositionierungDrehen (+ Shutter-Stopp) |
| Azimuth | OUT_IstwerteDrehen.diPositionDrehen / 100 |
| Slewing | bDrehenBewegung oder bShutterBewegung |
| FindHome / AtHome | bDrehantriebNullen/Referenzieren / bDrehantriebGenullt/referenziert |
| OpenShutter / CloseShutter | IN_Steuerung.bShutter_open / bShutter_close |
| ShutterStatus (0 offen,1 zu,2 öffnet,3 schließt,4 Fehler) | aus bShutterBewegung, bShutterInPosition, diPositionShutter, Alarmen |
| Connected / Fehler | OPC-UA-Verbindung, OUT_Status.bLivebit (toggelt 1 s), bBereit, bNotHalt, bSummenalarm |

Der Shutter öffnet von unten nach oben.

## MQTT (vorgesehen, abschaltbar)
Jeder Befehl an die SPS wird als `CommandEvent` an MQTT gemeldet (QoS 1), auch abgelehnte mit Grund. Beispiel:
`{"ts":"...","quelle":"alpaca","client":"192.168.10.23","befehl":"SlewToAzimuth","parameter":{"azimuth":180.0},
"sps":{"diPositionDrehen":18000,"bStartPositionierungDrehen":true},"ergebnis":"ausgefuehrt"}`
Topic-Struktur und Format später an die bestehenden Istdaten-Nachrichten der SPS anpassen.

## Offene Punkte (nicht raten – nachfragen oder konfigurierbar lassen)
- Handshake: Wer setzt Startbits zurück, wann?
- Shutter offen/zu: Endschalter oder Positionswert?
- Park-Position vorhanden?
- Gateway-Livebit an die SPS und Verhalten bei Ausfall
- Demo-Modus: Befehl oder Rückmeldung? Digitalausgänge 1–8 noch nötig?
- OPC-UA-Sicherheit (Policy, Benutzer, Zertifikate)
- MQTT-Broker und Topic-Format

## Testwerkzeuge
- UaExpert (OPC UA ansehen), ConformU (Alpaca-Konformität), ASCOM Alpaca Simulators (OmniSim),
  Python `alpyca` für Testskripte, Mosquitto als lokaler MQTT-Broker.
