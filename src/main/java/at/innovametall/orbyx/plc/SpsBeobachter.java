package at.innovametall.orbyx.plc;

/**
 * Wird über Änderungen an der SPS-Verbindung benachrichtigt. Aufrufe kommen aus Threads der OPC-UA-Bibliothek:
 * schnell zurückkehren, nicht blockieren. Ausnahmen werden geloggt und stören andere Beobachter nicht.
 */
public interface SpsBeobachter {

    default void zustandGeaendert(SpsZustand alt, SpsZustand neu) {
    }

    /** Ein Wert hat sich geändert ({@code wert == null}: unbekannt/ungültig). */
    default void wertGeaendert(String schluessel, Object wert) {
    }
}
