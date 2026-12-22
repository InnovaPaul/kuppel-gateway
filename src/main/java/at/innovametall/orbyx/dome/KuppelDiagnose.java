package at.innovametall.orbyx.dome;

import java.time.Instant;
import java.util.Map;

/**
 * Diagnose-Sicht auf die Kuppel für Statusseite und API: Verbindungszustand und alle SPS-Rohwerte.
 *
 * @param spsZustand Zustand der SPS-Verbindung (GETRENNT, VERBINDET, VERBUNDEN, LIVEBIT_AUSGEFALLEN)
 * @param gueltig    nur {@code true}, wenn die Werte aktuell und verlässlich sind
 * @param zeit       Zeitpunkt der Aufnahme
 * @param werte      Struktur -> (Variable -> Wert); Wert ist Boolean, Long oder {@code null} (unbekannt).
 *                   Reihenfolge wie in der Config.
 */
public record KuppelDiagnose(String spsZustand, boolean gueltig, Instant zeit,
                             Map<String, Map<String, Object>> werte) {
}
