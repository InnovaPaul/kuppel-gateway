package at.innovametall.orbyx.plc;

import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UShort;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Unveränderliche Momentaufnahme aller SPS-Werte.
 *
 * <p>Schlüssel wie in der Config: {@code "Struktur.Variable"}, z. B. {@code "OUT_Status.bLivebit"}.
 * Werte nur verwenden, wenn {@link #gueltig()} – sonst ist der Zustand der Kuppel unklar (Regel 1).
 *
 * @param werte   Werte im Milo-Typ (Boolean, Short, Integer, UShort); fehlt ein Schlüssel, ist der Wert unbekannt
 * @param zustand Verbindungszustand zum Zeitpunkt der Aufnahme
 * @param zeit    Zeitpunkt der Aufnahme
 */
public record SpsAbbild(Map<String, Object> werte, SpsZustand zustand, Instant zeit) {

    public SpsAbbild {
        werte = Collections.unmodifiableMap(new LinkedHashMap<>(werte));
    }

    /** Werte sind nur bei {@link SpsZustand#VERBUNDEN} gültig. */
    public boolean gueltig() {
        return zustand == SpsZustand.VERBUNDEN;
    }

    public Optional<Object> wert(String schluessel) {
        return Optional.ofNullable(werte.get(schluessel));
    }

    /** Bool-Wert oder leer, wenn unbekannt bzw. kein Bool. */
    public Optional<Boolean> bool(String schluessel) {
        return werte.get(schluessel) instanceof Boolean b ? Optional.of(b) : Optional.empty();
    }

    /** Zahlenwert (Int, DInt, Word) oder leer, wenn unbekannt bzw. keine Zahl. */
    public Optional<Long> zahl(String schluessel) {
        Object w = werte.get(schluessel);
        if (w instanceof UShort u) return Optional.of((long) u.intValue());
        if (w instanceof Number n) return Optional.of(n.longValue());
        return Optional.empty();
    }
}
