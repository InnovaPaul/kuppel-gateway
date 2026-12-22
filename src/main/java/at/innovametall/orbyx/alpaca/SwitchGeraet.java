package at.innovametall.orbyx.alpaca;

import at.innovametall.orbyx.dome.Auftraggeber;
import at.innovametall.orbyx.dome.BefehlErgebnis;
import at.innovametall.orbyx.dome.Geraet;
import at.innovametall.orbyx.dome.Kuppel;
import at.innovametall.orbyx.dome.KuppelStatus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Alpaca Switch (ISwitchV3): kuppelspezifische Schalter und Messwerte, damit z. B. N.I.N.A. sie nutzen kann.
 * Dieselbe Logik wie die eigene API ({@link Kuppel#schalten}) – keine doppelte Implementierung.
 *
 * <ul>
 *   <li>0–5: Licht Kuppel weiß/rot, Licht Container weiß/rot, Lüfter, Heizung (0/1, schaltbar)</li>
 *   <li>6: Remote-Betrieb (0/1; schreibbar nur mit {@code dome.freigaben.remoteAnwaehlenErlaubt}:
 *       1 = Remote anwählen, 0 = Local anwählen)</li>
 *   <li>7–10: Temperatur oben/unten (°C), Luftfeuchtigkeit oben/unten (%), nur lesen</li>
 * </ul>
 * Keine asynchronen Funktionen (CanAsync = false).
 */
final class SwitchGeraet extends AlpacaGeraet {

    /** Ein Schalter bzw. Messwert. {@code lesen} liefert null, wenn unbekannt. */
    private record Schalter(String name, String beschreibung, double min, double max, double schritt,
                            Function<KuppelStatus, Double> lesen, Geraet geraet, boolean remote) {
        boolean binaer() {
            return min == 0 && max == 1 && schritt == 1;
        }
    }

    private final List<Schalter> schalter = new ArrayList<>();

    SwitchGeraet(Kuppel kuppel, int nummer, String anlage, String version) {
        super(kuppel, "switch", nummer, "Orbyx Kuppel Schalter",
                "Licht, Lüfter, Heizung, Betriebsart und Klima der Kuppel", anlage, version);
        for (Geraet g : Geraet.values()) {
            schalter.add(new Schalter(g.bezeichnung(), g.bezeichnung() + " ein/aus (mit Rückmeldung der SPS)",
                    0, 1, 1, s -> binaer(s.geraete().get(g)), g, false));
        }
        schalter.add(new Schalter("Remote-Betrieb", "1 = Remote-Betrieb aktiv, 0 = nicht aktiv (Local)",
                0, 1, 1, s -> binaer(s.remote()), null, true));
        schalter.add(new Schalter("Temperatur oben", "Temperatur oben in °C", -40, 80, 0.1,
                KuppelStatus::temperaturObenC, null, false));
        schalter.add(new Schalter("Temperatur unten", "Temperatur unten in °C", -40, 80, 0.1,
                KuppelStatus::temperaturUntenC, null, false));
        schalter.add(new Schalter("Luftfeuchtigkeit oben", "Relative Luftfeuchtigkeit oben in %", 0, 100, 0.1,
                KuppelStatus::feuchteObenProzent, null, false));
        schalter.add(new Schalter("Luftfeuchtigkeit unten", "Relative Luftfeuchtigkeit unten in %", 0, 100, 0.1,
                KuppelStatus::feuchteUntenProzent, null, false));
    }

    @Override
    int schnittstellenVersion() {
        return 3;
    }

    @Override
    Object geraetGet(String methode, AlpacaParameter p) {
        return switch (methode) {
            case "maxswitch" -> schalter.size();
            case "getswitchname" -> schalter(p).name();
            case "getswitchdescription" -> schalter(p).beschreibung();
            case "minswitchvalue" -> schalter(p).min();
            case "maxswitchvalue" -> schalter(p).max();
            case "switchstep" -> schalter(p).schritt();
            case "canwrite" -> schreibbar(schalter(p));
            case "canasync" -> {
                schalter(p);
                yield false;
            }
            case "getswitchvalue" -> wert(schalter(p));
            case "getswitch" -> {
                Schalter s = schalter(p);
                yield wert(s) > s.min();
            }
            case "statechangecomplete" -> {
                schalter(p);
                throw AlpacaFehler.nichtImplementiert("StateChangeComplete (CanAsync = false)");
            }
            default -> throw unbekannt(methode);
        };
    }

    @Override
    Object geraetPut(String methode, AlpacaParameter p, Auftraggeber von) {
        switch (methode) {
            case "setswitch" -> {
                Schalter s = schalter(p);
                boolean an = p.bool("State");
                schreibbarPruefen(s);
                schalten(s, an, von);
            }
            case "setswitchvalue" -> {
                Schalter s = schalter(p);
                double wert = p.zahl("Value");
                schreibbarPruefen(s);
                if (Double.isNaN(wert) || wert < s.min() || wert > s.max()) {
                    throw AlpacaFehler.ungueltigerWert("Wert für " + s.name() + " muss zwischen " + s.min()
                            + " und " + s.max() + " liegen: " + wert);
                }
                // Zwischenwerte auf den nächsten Schritt runden (ASCOM; ConformU prüft das): 0/1-Schalter ab 0,5 ein
                double gerundet = s.min() + Math.round((wert - s.min()) / s.schritt()) * s.schritt();
                schalten(s, gerundet >= s.max(), von);
            }
            case "setswitchname" -> {
                schalter(p);
                throw AlpacaFehler.nichtImplementiert("SetSwitchName");
            }
            case "setasync", "setasyncvalue", "cancelasync" -> {
                schalter(p);
                throw AlpacaFehler.nichtImplementiert(methode + " (CanAsync = false)");
            }
            default -> throw unbekannt(methode);
        }
        return KEIN_WERT;
    }

    @Override
    Map<String, Object> geraeteZustand() {
        KuppelStatus st = kuppel.status();
        Map<String, Object> z = new LinkedHashMap<>();
        for (int i = 0; i < schalter.size(); i++) {
            Schalter s = schalter.get(i);
            Double w = s.lesen().apply(st);
            if (w == null) continue;
            z.put("GetSwitch" + i, w > s.min());
            z.put("GetSwitchValue" + i, w);
        }
        return z;
    }

    // ---- Hilfen ------------------------------------------------------------------------------------

    private Schalter schalter(AlpacaParameter p) {
        int id = p.ganzzahl("Id");
        if (id < 0 || id >= schalter.size()) {
            throw AlpacaFehler.ungueltigerWert("Id muss zwischen 0 und " + (schalter.size() - 1) + " liegen: " + id);
        }
        return schalter.get(id);
    }

    private boolean schreibbar(Schalter s) {
        return s.geraet() != null || (s.remote() && kuppel.remoteAnwaehlenErlaubt());
    }

    private void schreibbarPruefen(Schalter s) {
        if (!schreibbar(s)) throw AlpacaFehler.nichtImplementiert("Schreiben von \"" + s.name() + "\" (CanWrite = false)");
    }

    private double wert(Schalter s) {
        verbundenPruefen();
        Double w = s.lesen().apply(kuppel.status());
        if (w == null) throw AlpacaFehler.ungueltigeOperation(s.name() + ": Wert derzeit unbekannt");
        return w;
    }

    private void schalten(Schalter s, boolean an, Auftraggeber von) {
        verbundenPruefen();
        BefehlErgebnis e;
        if (s.geraet() != null) e = kuppel.schalten(s.geraet(), an, von);
        else e = an ? kuppel.remoteAnwaehlen(von) : kuppel.localAnwaehlen(von);
        AlpacaFehler.pruefen(e);
    }

    private static Double binaer(Boolean b) {
        return b == null ? null : (b ? 1.0 : 0.0);
    }
}
