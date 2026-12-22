package at.innovametall.orbyx.dome;

/** Zustand des Shutters mit dem Zahlenwert nach Alpaca ({@code ShutterStatus}). */
public enum ShutterStatus {
    OFFEN(0),
    ZU(1),
    OEFFNET(2),
    SCHLIESST(3),
    FEHLER(4);

    private final int alpacaWert;

    ShutterStatus(int alpacaWert) {
        this.alpacaWert = alpacaWert;
    }

    public int alpacaWert() {
        return alpacaWert;
    }
}
