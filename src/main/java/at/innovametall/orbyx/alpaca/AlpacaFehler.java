package at.innovametall.orbyx.alpaca;

import at.innovametall.orbyx.dome.BefehlErgebnis;

/**
 * Alpaca-Fehler mit fester Nummer (Vorbild alpyca: eine Exception je Fehlerart). Die REST-Schicht macht daraus
 * {@code ErrorNumber}/{@code ErrorMessage} bei HTTP 200.
 */
public class AlpacaFehler extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public static final int NOT_IMPLEMENTED = 0x400;
    public static final int INVALID_VALUE = 0x401;
    public static final int NOT_CONNECTED = 0x407;
    public static final int INVALID_OPERATION = 0x40B;
    public static final int ACTION_NOT_IMPLEMENTED = 0x40C;
    /** Treiberspezifisch: Fehler beim Schreiben an die SPS oder keine Quittung. */
    public static final int SPS_FEHLER = 0x500;

    private final int nummer;

    public AlpacaFehler(int nummer, String text) {
        super(text);
        this.nummer = nummer;
    }

    public int nummer() {
        return nummer;
    }

    public static AlpacaFehler nichtImplementiert(String was) {
        return new AlpacaFehler(NOT_IMPLEMENTED, was + " wird von dieser Kuppel nicht unterstützt");
    }

    public static AlpacaFehler ungueltigerWert(String text) {
        return new AlpacaFehler(INVALID_VALUE, text);
    }

    public static AlpacaFehler nichtVerbunden() {
        return new AlpacaFehler(NOT_CONNECTED, "Nicht verbunden (Connect aufrufen; SPS-Verbindung muss gültig sein)");
    }

    public static AlpacaFehler ungueltigeOperation(String text) {
        return new AlpacaFehler(INVALID_OPERATION, text);
    }

    /** Wirft passend zum Ergebnis eines Kuppel-Befehls, wenn er nicht ausgeführt wurde. */
    static void pruefen(BefehlErgebnis e) {
        if (e.ok()) return;
        int nummer = switch (e.fehlerart()) {
            case NICHT_VERBUNDEN -> NOT_CONNECTED;
            case UNGUELTIGER_WERT -> INVALID_VALUE;
            case UNGUELTIGE_OPERATION -> INVALID_OPERATION;
            case SPS_FEHLER, KEINE -> SPS_FEHLER;
        };
        throw new AlpacaFehler(nummer, e.grund());
    }
}
