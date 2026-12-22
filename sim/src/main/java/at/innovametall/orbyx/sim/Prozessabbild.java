package at.innovametall.orbyx.sim;

import at.innovametall.orbyx.plc.VariablenTyp;

import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UShort;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Werte aller DB-Variablen, Schlüssel {@code "Struktur.variable"} (z. B. {@code "OUT_Status.bLivebit"}).
 *
 * <p>Das Kuppelmodell rechnet nur hiermit und kennt kein OPC UA. Variablen, die nicht in der Config stehen,
 * lesen sich als 0/false; Schreibzugriffe darauf werden ignoriert. Geänderte Werte werden gemerkt, damit nur sie
 * an den OPC-UA-Server zurückgeschrieben werden.
 */
public final class Prozessabbild {

    private final Map<String, VariablenTyp> typen = new LinkedHashMap<>();
    private final Map<String, Object> werte = new LinkedHashMap<>();
    private final Set<String> geaendert = new LinkedHashSet<>();
    private final java.util.ArrayDeque<Eintrag> protokoll = new java.util.ArrayDeque<>();

    /** Ein Eintrag im Befehlsprotokoll: Wert einer {@code IN_*}-Variable geändert (vom Client oder von der SPS). */
    public record Eintrag(long zeitMs, String schluessel, Object wert, boolean vonSps) {
    }

    /** So viele Einträge behält das Befehlsprotokoll. */
    public static final int PROTOKOLL_LAENGE = 40;

    public static String schluessel(String struktur, String variable) {
        return struktur + "." + variable;
    }

    public synchronized void anlegen(String schluessel, VariablenTyp typ) {
        typen.put(schluessel, typ);
        werte.put(schluessel, typ.nullwert());
    }

    public synchronized Set<String> schluessel() {
        return new LinkedHashSet<>(typen.keySet());
    }

    public synchronized boolean vorhanden(String schluessel) {
        return typen.containsKey(schluessel);
    }

    public synchronized VariablenTyp typ(String schluessel) {
        return typen.get(schluessel);
    }

    /** Rohwert im Milo-Typ (Boolean, Short, Integer, UShort) oder {@code null}, wenn nicht vorhanden. */
    public synchronized Object roh(String schluessel) {
        return werte.get(schluessel);
    }

    public synchronized boolean bool(String schluessel) {
        Object w = werte.get(schluessel);
        return w instanceof Boolean b && b;
    }

    public synchronized long zahl(String schluessel) {
        Object w = werte.get(schluessel);
        if (w instanceof UShort u) return u.intValue();
        if (w instanceof Number n) return n.longValue();
        if (w instanceof Boolean b) return b ? 1 : 0;
        return 0;
    }

    /** Setzt einen Wert (wird in den passenden Typ gewandelt). Merkt sich die Änderung. */
    public synchronized void setzen(String schluessel, Object wert) {
        VariablenTyp typ = typen.get(schluessel);
        if (typ == null) {
            return;
        }
        Object neu = typ.wandeln(wert);
        Object alt = werte.put(schluessel, neu);
        if (!neu.equals(alt)) {
            geaendert.add(schluessel);
            protokollieren(schluessel, neu, true);
        }
    }

    /** Übernimmt einen Wert von außen (OPC UA), ohne ihn als Änderung des Modells zu merken. */
    public synchronized void uebernehmen(String schluessel, Object wert) {
        VariablenTyp typ = typen.get(schluessel);
        if (typ != null && wert != null) {
            Object neu = typ.wandeln(wert);
            Object alt = werte.put(schluessel, neu);
            if (!neu.equals(alt)) protokollieren(schluessel, neu, false);
        }
    }

    private void protokollieren(String schluessel, Object wert, boolean vonSps) {
        if (!schluessel.startsWith("IN_")) return;
        protokoll.addLast(new Eintrag(System.currentTimeMillis(), schluessel, wert, vonSps));
        while (protokoll.size() > PROTOKOLL_LAENGE) protokoll.removeFirst();
    }

    /** Alle Werte als Zahl bzw. Boolean (UShort als int), Reihenfolge wie angelegt. */
    public synchronized Map<String, Object> alle() {
        Map<String, Object> m = new LinkedHashMap<>();
        werte.forEach((k, w) -> m.put(k, w instanceof UShort u ? u.intValue() : w));
        return m;
    }

    /** Die letzten Änderungen an {@code IN_*}-Variablen, älteste zuerst. */
    public synchronized java.util.List<Eintrag> protokoll() {
        return java.util.List.copyOf(protokoll);
    }

    /** Liefert die seit dem letzten Aufruf geänderten Schlüssel und setzt die Liste zurück. */
    public synchronized Set<String> geaenderteAbholen() {
        Set<String> kopie = new LinkedHashSet<>(geaendert);
        geaendert.clear();
        return kopie;
    }
}
