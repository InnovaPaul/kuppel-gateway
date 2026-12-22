package at.innovametall.orbyx.dome;

import java.util.Objects;

/**
 * Wer einen Befehl gibt – für Protokoll und CommandEvent.
 *
 * @param quelle z. B. {@code alpaca}, {@code web}, {@code test}
 * @param client Adresse des Clients (IP) oder leer
 */
public record Auftraggeber(String quelle, String client) {

    public Auftraggeber {
        Objects.requireNonNull(quelle);
        client = client == null ? "" : client;
    }

    public static Auftraggeber von(String quelle) {
        return new Auftraggeber(quelle, "");
    }
}
