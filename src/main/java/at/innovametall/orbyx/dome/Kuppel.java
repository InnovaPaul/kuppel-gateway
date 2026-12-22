package at.innovametall.orbyx.dome;

import at.innovametall.orbyx.plc.Sps;
import at.innovametall.orbyx.plc.SpsAbbild;
import at.innovametall.orbyx.plc.SpsBeobachter;
import at.innovametall.orbyx.plc.SpsZustand;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Die Kuppel aus Sicht von Alpaca, eigener API und Weboberfläche (Regel 6: diese sprechen nur hiermit,
 * nie direkt mit {@code plc}).
 *
 * <p>Stand: nur lesende Diagnose (Statusseite). Befehle, Einheiten und Sicherheitslogik folgen im Schritt {@code dome}.
 */
public final class Kuppel {

    private final Sps sps;
    private final Map<String, List<String>> struktur;

    /**
     * @param sps      Zugriff auf die SPS
     * @param struktur Strukturen und Variablen in Anzeigereihenfolge (aus {@code plc.nodes})
     */
    public Kuppel(Sps sps, Map<String, ? extends Map<String, ?>> struktur) {
        this.sps = Objects.requireNonNull(sps);
        Map<String, List<String>> s = new LinkedHashMap<>();
        struktur.forEach((name, vars) -> s.put(name, List.copyOf(vars.keySet())));
        this.struktur = Collections.unmodifiableMap(s);
    }

    /** Momentaufnahme für die Diagnose; Werte als Boolean/Long, unbekannt = {@code null}. */
    public KuppelDiagnose diagnose() {
        SpsAbbild abbild = sps.abbild();
        Map<String, Map<String, Object>> werte = new LinkedHashMap<>();
        struktur.forEach((name, vars) -> {
            Map<String, Object> v = new LinkedHashMap<>();
            for (String var : vars) {
                String schluessel = name + "." + var;
                Object wert = abbild.bool(schluessel).<Object>map(b -> b)
                        .or(() -> abbild.zahl(schluessel).map(z -> z))
                        .orElse(null);
                v.put(var, wert);
            }
            werte.put(name, Collections.unmodifiableMap(v));
        });
        return new KuppelDiagnose(abbild.zustand().name(), abbild.gueltig(), abbild.zeit(),
                Collections.unmodifiableMap(werte));
    }

    /** Benachrichtigt bei jeder Änderung (Wert oder Verbindungszustand). Schnell zurückkehren! */
    public void beiAenderung(Runnable aktion) {
        Objects.requireNonNull(aktion);
        sps.beobachten(new SpsBeobachter() {
            @Override
            public void zustandGeaendert(SpsZustand alt, SpsZustand neu) {
                aktion.run();
            }

            @Override
            public void wertGeaendert(String schluessel, Object wert) {
                aktion.run();
            }
        });
    }
}
