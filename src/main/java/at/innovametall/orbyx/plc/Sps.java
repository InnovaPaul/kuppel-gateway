package at.innovametall.orbyx.plc;

import java.util.SequencedMap;

/**
 * Zugriff auf die Kuppel-SPS – die einzige Schnittstelle, über die {@code dome} mit der SPS spricht (Regel 6).
 *
 * <p>Schlüssel der Variablen wie in der Config: {@code "Struktur.Variable"}.
 */
public interface Sps extends AutoCloseable {

    /** Startet den Verbindungsaufbau im Hintergrund (kehrt sofort zurück). */
    void start();

    SpsZustand zustand();

    /** Momentaufnahme aller Werte; nur verwenden, wenn {@link SpsAbbild#gueltig()}. */
    SpsAbbild abbild();

    void beobachten(SpsBeobachter beobachter);

    /**
     * Schreibt einen Wert in eine {@code IN_*}-Variable. Abgelehnt (nichts wird gesendet) im Nur-Lese-Modus,
     * ohne gültige Verbindung, bei unbekannter oder {@code OUT_*}-Variable und bei unpassendem Wert.
     * Keine automatische Wiederholung.
     */
    SchreibErgebnis schreiben(String schluessel, Object wert);

    /**
     * Schreibt mehrere Werte strikt nacheinander (z. B. erst Sollwert, dann Startbit). Jeder Wert ist eine eigene
     * Anfrage; beim ersten Fehler wird abgebrochen und dessen Ergebnis geliefert.
     */
    default SchreibErgebnis schreibenNacheinander(SequencedMap<String, Object> werte) {
        SchreibErgebnis letztes = null;
        for (var eintrag : werte.entrySet()) {
            letztes = schreiben(eintrag.getKey(), eintrag.getValue());
            if (!letztes.ok()) {
                return letztes;
            }
        }
        return letztes == null ? SchreibErgebnis.abgelehnt("", "nichts zu schreiben") : letztes;
    }

    @Override
    void close();
}
