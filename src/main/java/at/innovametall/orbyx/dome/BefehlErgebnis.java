package at.innovametall.orbyx.dome;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ergebnis eines Befehls an die Kuppel – auch abgelehnte und gescheiterte Befehle werden so gemeldet
 * (Grundlage für CommandEvent/MQTT und die Alpaca-Fehlernummern).
 *
 * @param befehl      welcher Befehl
 * @param auftraggeber wer ihn gegeben hat
 * @param parameter   Parameter des Befehls (z. B. azimuth)
 * @param status      AUSGEFUEHRT, ABGELEHNT (nichts geschrieben) oder FEHLER (beim Schreiben / ohne Quittung)
 * @param fehlerart   Art des Fehlers, passend zu einer Alpaca-Fehlernummer; KEINE bei Erfolg
 * @param grund       Klartext für Log, Oberfläche und Alpaca-ErrorMessage
 * @param geschrieben was tatsächlich an die SPS geschrieben wurde (Variable -> Wert), in Reihenfolge
 * @param zeit        Zeitpunkt
 */
public record BefehlErgebnis(Befehl befehl, Auftraggeber auftraggeber, Map<String, Object> parameter, Status status,
                             Fehlerart fehlerart, String grund, Map<String, Object> geschrieben, Instant zeit) {

    public enum Status { AUSGEFUEHRT, ABGELEHNT, FEHLER }

    public enum Fehlerart {
        KEINE,
        /** Keine gültige Verbindung zur SPS (Alpaca NotConnected 0x407). */
        NICHT_VERBUNDEN,
        /** Parameter außerhalb des erlaubten Bereichs (Alpaca InvalidValue 0x401). */
        UNGUELTIGER_WERT,
        /** Im aktuellen Zustand nicht erlaubt: Nur-Lese-Modus, Not-Halt, Alarm, Local ... (InvalidOperation 0x40B). */
        UNGUELTIGE_OPERATION,
        /** Schreiben fehlgeschlagen oder keine Quittung der SPS (Alpaca UnspecifiedError 0x4FF). */
        SPS_FEHLER
    }

    public BefehlErgebnis {
        parameter = Collections.unmodifiableMap(new LinkedHashMap<>(parameter));
        geschrieben = Collections.unmodifiableMap(new LinkedHashMap<>(geschrieben));
    }

    public boolean ok() {
        return status == Status.AUSGEFUEHRT;
    }
}
