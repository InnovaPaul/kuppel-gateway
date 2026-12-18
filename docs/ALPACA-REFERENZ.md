# Alpaca-Referenz (Auszug für das Kuppel-Gateway)

Stand: 2026-12-18. Zusammenfassung, damit nicht jede Sitzung die Quellen neu lesen muss. Bei Zweifeln gilt die Quelle.

## Quellen
- API (Swagger): https://ascom-standards.org/api/#/ – relevant vor allem **„Dome Specific Methods“**
  - Spezifikation als Datei: https://ascom-standards.org/api/AlpacaDeviceAPI_v1.yaml (OpenAPI, inkl. Platform 7)
  - Management: https://ascom-standards.org/api/AlpacaManagementAPI_v1.yaml
- Fehlerfälle je Methode (wann InvalidValue, NotConnected usw.) stehen **nicht** in der YAML, sondern unter
  https://ascom-standards.org/newdocs/dome.html (noch nicht ausgewertet – vor Umsetzung von `dome`/`alpaca` lesen)
- Python-Client alpyca als Vorbild für die Struktur: https://ascom-standards.org/alpyca/alpacaclasses.html
  (Detailseiten: `alpaca.dome.html`, `alpaca.device.html`, `alpaca.exceptions.html`)

## Allgemeine Regeln
- Pfade: `/api/v1/{device_type}/{device_number}/{methode}`, alles **klein geschrieben**, Groß-/Kleinschreibung zählt.
- Parameternamen dagegen **nicht** case-sensitiv (z. B. `Azimuth`, `azimuth`, `AZIMUTH` akzeptieren).
- GET: Parameter im Query-String. PUT: Formular-Body `application/x-www-form-urlencoded`.
- Standardparameter: `ClientID`, `ClientTransactionID` (beide optional, uint32).
- Antwort (JSON): `Value` (nur bei Rückgabewerten), `ErrorNumber` (0 = ok), `ErrorMessage` ("" = ok),
  `ClientTransactionID` (Echo, 0 wenn keiner kam), `ServerTransactionID` (eindeutig je Anfrage).
- HTTP 200 = Anfrage verstanden (Fehler stehen dann in `ErrorNumber`!). 400 = Anfrage unverständlich
  (falsche Gerätenummer, falscher Pfad), Text-Body. 500 = unerwarteter interner Fehler, Text-Body.

## Fehlernummern
| Nummer | Name | Wann |
|---|---|---|
| 0x400 (1024) | NotImplemented | Methode/Eigenschaft nicht unterstützt (+ passendes `Can...` = false) |
| 0x401 (1025) | InvalidValue | ungültiger Wert (z. B. Azimut außerhalb 0..360) |
| 0x402 (1026) | ValueNotSet | Wert gelesen, bevor er gesetzt wurde |
| 0x407 (1031) | NotConnected | Gerät nicht verbunden |
| 0x408 (1032) | Parked | Bewegung im geparkten Zustand |
| 0x409 (1033) | Slaved | Bewegung im Slave-Modus |
| 0x40B (1035) | InvalidOperation | Befehl im aktuellen Zustand nicht erlaubt |
| 0x40C (1036) | ActionNotImplemented | unbekannte `Action` |
| 0x40E (1038) | OperationCancelled | laufende Operation abgebrochen |
| 0x500–0xFFF | Treiberspezifisch | eigene Fehler (z. B. SPS-Alarm, Not-Halt) |

## Dome – Eigenschaften (GET)
`altitude`, `athome`, `atpark`, `azimuth`, `canfindhome`, `canpark`, `cansetaltitude`, `cansetazimuth`,
`cansetpark`, `cansetshutter`, `canslave`, `cansyncazimuth`, `shutterstatus`, `slaved` (auch PUT), `slewing`

## Dome – Methoden (PUT)
| Methode | Parameter | Bedeutung |
|---|---|---|
| `abortslew` | – | sofort jede Bewegung stoppen, auch Shutter |
| `closeshutter` / `openshutter` | – | Shutter schließen/öffnen, kehrt sofort zurück |
| `findhome` | – | Home suchen, kehrt sofort zurück |
| `park` / `setpark` | – | Park-Position anfahren / aktuelle Position als Park speichern |
| `slewtoaltitude` | `Altitude` | Höhe des Spalts (nur bei Shutter mit Höhenverstellung) |
| `slewtoazimuth` | `Azimuth` | Azimut anfahren (0 = Nord, 90 = Ost), kehrt sofort zurück |
| `synctoazimuth` | `Azimuth` | aktuelle Position als Azimut übernehmen, ohne Bewegung |
| `slaved` | `Slaved` | Kuppel dem Teleskop nachführen lassen |

Bewegungen laufen **asynchron**: Methode startet, Fortschritt über `slewing` bzw. `shutterstatus`.

`ShutterState`: 0 Open, 1 Closed, 2 Opening, 3 Closing, 4 Error.

## Gemeinsame Methoden aller Geräte
GET: `connected`, `connecting`, `devicestate` (Liste `{Name, Value}`), `description`, `driverinfo`,
`driverversion`, `interfaceversion`, `name`, `supportedactions`.
PUT: `connected` (`Connected`), `connect`, `disconnect` (Platform 7, asynchron), `action` (`Action`, `Parameters`),
`commandblind`/`commandbool`/`commandstring` (veraltet → NotImplemented).

## Management-API
- `GET /management/apiversions` → `Value: [1]`
- `GET /management/v1/description` → `Value: {ServerName, Manufacturer, ManufacturerVersion, Location}`
- `GET /management/v1/configureddevices` → `Value: [{DeviceName, DeviceType, DeviceNumber, UniqueID}]`
- Keine Discovery (siehe CLAUDE.md).

## Struktur-Vorbild alpyca → Java-Server
- Eine Basisklasse für die gemeinsamen Methoden (alpyca: `Device`), je Gerätetyp eine Unterklasse (`Dome`, ...).
- Enums je Gerätetyp als eigene Typen (`ShutterState`).
- Fehler als eigene Exception-Klassen mit fester Fehlernummer (`NotImplementedException` 0x400 usw.);
  die REST-Schicht wandelt sie einheitlich in `ErrorNumber`/`ErrorMessage` um.
- `Can...`-Eigenschaften stehen direkt beim Gerät, je eine pro optionaler Funktion.
