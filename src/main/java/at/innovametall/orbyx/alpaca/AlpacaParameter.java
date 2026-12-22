package at.innovametall.orbyx.alpaca;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Parameter einer Alpaca-Anfrage (GET: Query-String, PUT: Formular). Namen ohne Groß-/Kleinschreibung.
 * Fehlt ein Pflichtparameter oder ist er nicht lesbar, ist die Anfrage unverständlich: {@link UngueltigeAnfrage}
 * (HTTP 400). Ein lesbarer, aber unzulässiger Wert ist dagegen ein InvalidValue der Methode.
 */
final class AlpacaParameter {

    /** Anfrage nicht verständlich -> HTTP 400 mit Text. */
    static final class UngueltigeAnfrage extends RuntimeException {
        private static final long serialVersionUID = 1L;

        UngueltigeAnfrage(String text) {
            super(text);
        }
    }

    private final Map<String, String> werte = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    AlpacaParameter(Map<String, List<String>> roh) {
        roh.forEach((name, liste) -> {
            if (!liste.isEmpty()) werte.put(name, liste.getFirst());
        });
    }

    String text(String name) {
        String w = werte.get(name);
        if (w == null) throw new UngueltigeAnfrage("Parameter " + name + " fehlt");
        return w;
    }

    double zahl(String name) {
        String w = text(name).trim();
        try {
            return Double.parseDouble(w);
        } catch (NumberFormatException e) {
            throw new UngueltigeAnfrage("Parameter " + name + " ist keine Zahl: " + w);
        }
    }

    int ganzzahl(String name) {
        String w = text(name).trim();
        try {
            return Integer.parseInt(w);
        } catch (NumberFormatException e) {
            throw new UngueltigeAnfrage("Parameter " + name + " ist keine ganze Zahl: " + w);
        }
    }

    boolean bool(String name) {
        String w = text(name).trim().toLowerCase(Locale.ROOT);
        return switch (w) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new UngueltigeAnfrage("Parameter " + name + " ist nicht true/false: " + w);
        };
    }

    /** ClientID/ClientTransactionID: optional, uint32; fehlt oder unlesbar -> 0. */
    long uint32(String name) {
        String w = werte.get(name);
        if (w == null) return 0;
        try {
            long l = Long.parseLong(w.trim());
            return l < 0 || l > 0xFFFF_FFFFL ? 0 : l;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
