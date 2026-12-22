package at.innovametall.orbyx.plc;

import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UShort;

import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.ushort;

/**
 * Datentyp einer DB-Variable, abgeleitet aus dem Siemens-Präfix des Namens:
 * {@code b} = Bool, {@code i} = Int, {@code di} = DInt, {@code w} = Word.
 */
public enum VariablenTyp {
    BOOL(NodeIds.Boolean),
    INT(NodeIds.Int16),
    DINT(NodeIds.Int32),
    WORD(NodeIds.UInt16);

    private final NodeId dataType;

    VariablenTyp(NodeId dataType) {
        this.dataType = dataType;
    }

    public NodeId dataType() {
        return dataType;
    }

    public static VariablenTyp ausName(String variablenName) {
        if (variablenName.startsWith("di")) return DINT;
        if (variablenName.startsWith("b")) return BOOL;
        if (variablenName.startsWith("i")) return INT;
        if (variablenName.startsWith("w")) return WORD;
        throw new IllegalArgumentException("Unbekanntes Präfix, Datentyp nicht ableitbar: " + variablenName);
    }

    /** Anfangswert im passenden Java-Typ. */
    public Object nullwert() {
        return wandeln(0);
    }

    /** Wandelt Boolean/Number in den Java-Typ, den Milo für diesen OPC-UA-Typ erwartet. */
    public Object wandeln(Object wert) {
        return switch (this) {
            case BOOL -> wert instanceof Boolean b ? b : ((Number) wert).intValue() != 0;
            case INT -> (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, zahl(wert)));
            case DINT -> (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, zahl(wert)));
            case WORD -> ushort((int) Math.max(0, Math.min(0xFFFF, zahl(wert))));
        };
    }

    /**
     * Strenge Umwandlung für Schreibzugriffe auf die SPS: falscher Typ oder Wert außerhalb des Wertebereichs
     * ist ein Fehler (kein stilles Abschneiden).
     *
     * @throws IllegalArgumentException wenn der Wert nicht passt
     */
    public Object wandelnStreng(Object wert) {
        if (wert == null) {
            throw new IllegalArgumentException("Wert fehlt");
        }
        if (this == BOOL) {
            if (wert instanceof Boolean) return wert;
            throw new IllegalArgumentException("Bool erwartet, erhalten: " + wert);
        }
        if (!(wert instanceof Number || wert instanceof UShort)) {
            throw new IllegalArgumentException("Zahl erwartet, erhalten: " + wert);
        }
        double d = wert instanceof UShort u ? u.intValue() : ((Number) wert).doubleValue();
        if (d != Math.rint(d)) {
            throw new IllegalArgumentException("Ganzzahl erwartet, erhalten: " + wert);
        }
        long l = (long) d;
        long min = switch (this) {
            case INT -> Short.MIN_VALUE;
            case DINT -> Integer.MIN_VALUE;
            default -> 0;
        };
        long max = switch (this) {
            case INT -> Short.MAX_VALUE;
            case DINT -> Integer.MAX_VALUE;
            default -> 0xFFFF;
        };
        if (l < min || l > max) {
            throw new IllegalArgumentException(name() + " außerhalb " + min + ".." + max + ": " + wert);
        }
        return wandeln(l);
    }

    private static long zahl(Object wert) {
        if (wert instanceof Boolean b) return b ? 1 : 0;
        if (wert instanceof UShort u) return u.intValue();
        return Math.round(((Number) wert).doubleValue());
    }
}
