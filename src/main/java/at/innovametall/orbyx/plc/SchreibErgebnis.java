package at.innovametall.orbyx.plc;

/**
 * Ergebnis eines Schreibversuchs an die SPS. Schreiben wirft keine Ausnahmen; der Aufrufer entscheidet anhand des
 * Ergebnisses. Es wird nie automatisch wiederholt (Regel 1).
 *
 * @param status    OK, ABGELEHNT (nicht an die SPS gesendet) oder FEHLER (gesendet bzw. versucht, aber gescheitert)
 * @param schluessel betroffene Variable
 * @param grund     Klartext bei ABGELEHNT/FEHLER, sonst leer
 */
public record SchreibErgebnis(Status status, String schluessel, String grund) {

    public enum Status { OK, ABGELEHNT, FEHLER }

    public static SchreibErgebnis ok(String schluessel) {
        return new SchreibErgebnis(Status.OK, schluessel, "");
    }

    public static SchreibErgebnis abgelehnt(String schluessel, String grund) {
        return new SchreibErgebnis(Status.ABGELEHNT, schluessel, grund);
    }

    public static SchreibErgebnis fehler(String schluessel, String grund) {
        return new SchreibErgebnis(Status.FEHLER, schluessel, grund);
    }

    public boolean ok() {
        return status == Status.OK;
    }
}
