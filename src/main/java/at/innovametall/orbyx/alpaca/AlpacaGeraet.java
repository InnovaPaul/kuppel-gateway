package at.innovametall.orbyx.alpaca;

import at.innovametall.orbyx.dome.Auftraggeber;
import at.innovametall.orbyx.dome.Kuppel;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Basisklasse eines Alpaca-Geräts (Vorbild alpyca {@code Device}): alle Methoden, die jedes Gerät hat.
 * Unterklassen ergänzen ihre eigenen über {@link #geraetGet} und {@link #geraetPut}.
 *
 * <p>Connected = vom Client gewünscht UND die SPS-Verbindung ist gültig. Ohne Connected gibt es NotConnected statt
 * veralteter Werte. Connect/Disconnect sind sofort erledigt (Connecting ist immer false).
 */
abstract class AlpacaGeraet {

    /** Rückgabe von Methoden ohne Wert (die Antwort enthält dann kein {@code Value}). */
    static final Object KEIN_WERT = new Object();

    protected final Kuppel kuppel;
    private final String typ;
    private final int nummer;
    private final String name;
    private final String beschreibung;
    private final String treiberVersion;
    private final String eindeutigeId;
    private volatile boolean gewuenscht;

    /**
     * @param typ        Gerätetyp im Pfad, klein geschrieben ({@code dome}, {@code switch})
     * @param name       kurzer Anzeigename
     * @param anlage     Kennung der Anlage (Servername + Standort aus der Config), Grundlage der UniqueID
     * @param version    Version des Gateways
     */
    AlpacaGeraet(Kuppel kuppel, String typ, int nummer, String name, String beschreibung, String anlage,
                 String version) {
        this.kuppel = kuppel;
        this.typ = typ;
        this.nummer = nummer;
        this.name = name;
        this.beschreibung = beschreibung;
        this.treiberVersion = kurzeVersion(version);
        // stabil, solange Servername/Standort gleich bleiben
        this.eindeutigeId = UUID.nameUUIDFromBytes((anlage + "|" + typ + "|" + nummer)
                .getBytes(StandardCharsets.UTF_8)).toString();
    }

    String typ() {
        return typ;
    }

    int nummer() {
        return nummer;
    }

    String name() {
        return name;
    }

    String eindeutigeId() {
        return eindeutigeId;
    }

    /** Version der Geräteschnittstelle (Dome und Switch: 3). */
    abstract int schnittstellenVersion();

    abstract Object geraetGet(String methode, AlpacaParameter p);

    abstract Object geraetPut(String methode, AlpacaParameter p, Auftraggeber von);

    /** Inhalt von DeviceState (ohne TimeStamp), nur bekannte Werte. */
    abstract Map<String, Object> geraeteZustand();

    // ---- gemeinsame Methoden -----------------------------------------------------------------------

    final Object get(String methode, AlpacaParameter p) {
        return switch (methode) {
            case "connected" -> verbunden();
            case "connecting" -> false;
            case "description" -> beschreibung;
            case "driverinfo" -> "Orbyx Kuppel-Gateway: ASCOM Alpaca -> OPC UA -> SPS S7-1500";
            case "driverversion" -> treiberVersion;
            case "interfaceversion" -> schnittstellenVersion();
            case "name" -> name;
            case "supportedactions" -> List.of();
            case "devicestate" -> {
                verbundenPruefen();
                List<Map<String, Object>> liste = new ArrayList<>();
                geraeteZustand().forEach((n, w) -> liste.add(eintrag(n, w)));
                liste.add(eintrag("TimeStamp", Instant.now().toString()));
                yield liste;
            }
            default -> geraetGet(methode, p);
        };
    }

    final Object put(String methode, AlpacaParameter p, Auftraggeber von) {
        switch (methode) {
            case "connected" -> {
                gewuenscht = p.bool("Connected");
                if (gewuenscht && !kuppel.status().gueltig()) {
                    throw new AlpacaFehler(AlpacaFehler.SPS_FEHLER,
                            "Keine gültige Verbindung zur SPS (" + kuppel.status().spsZustand() + ")");
                }
                return KEIN_WERT;
            }
            case "connect" -> {
                gewuenscht = true;
                return KEIN_WERT;
            }
            case "disconnect" -> {
                gewuenscht = false;
                return KEIN_WERT;
            }
            case "action" -> {
                String aktion = p.text("Action");
                throw new AlpacaFehler(AlpacaFehler.ACTION_NOT_IMPLEMENTED, "Unbekannte Action: " + aktion);
            }
            case "commandblind", "commandbool", "commandstring" -> throw AlpacaFehler.nichtImplementiert(methode);
            default -> {
                return geraetPut(methode, p, von);
            }
        }
    }

    boolean verbunden() {
        return gewuenscht && kuppel.status().gueltig();
    }

    void verbundenPruefen() {
        if (!verbunden()) throw AlpacaFehler.nichtVerbunden();
    }

    static AlpacaParameter.UngueltigeAnfrage unbekannt(String methode) {
        return new AlpacaParameter.UngueltigeAnfrage("Unbekannte Methode oder falsche HTTP-Methode: " + methode);
    }

    private static Map<String, Object> eintrag(String name, Object wert) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Name", name);
        m.put("Value", wert);
        return m;
    }

    /** "0.1.0-SNAPSHOT" -> "0.1" (Alpaca: DriverVersion im Format n.n). */
    static String kurzeVersion(String version) {
        String[] teile = version.split("[^0-9]+");
        if (teile.length >= 2 && !teile[0].isEmpty()) return teile[0] + "." + teile[1];
        return "0.0";
    }
}
