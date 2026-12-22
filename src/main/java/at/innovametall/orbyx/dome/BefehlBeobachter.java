package at.innovametall.orbyx.dome;

/**
 * Wird nach jedem Befehl aufgerufen (auch abgelehnten). Später hängt hier der CommandEvent-Verteiler (MQTT).
 * Muss schnell zurückkehren und darf nicht werfen; Ausnahmen werden geloggt und ignoriert.
 */
@FunctionalInterface
public interface BefehlBeobachter {
    void befehl(BefehlErgebnis ergebnis);
}
