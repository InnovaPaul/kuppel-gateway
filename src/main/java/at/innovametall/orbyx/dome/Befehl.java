package at.innovametall.orbyx.dome;

/** Befehle an die Kuppel (Namen wie in Alpaca, wo es sie dort gibt). */
public enum Befehl {
    SLEW_TO_AZIMUTH("SlewToAzimuth"),
    ABORT_SLEW("AbortSlew"),
    FIND_HOME("FindHome"),
    OPEN_SHUTTER("OpenShutter"),
    CLOSE_SHUTTER("CloseShutter"),
    RESET("Reset"),
    GERAET_SCHALTEN("GeraetSchalten"),
    LOCAL_ANWAEHLEN("LocalAnwaehlen"),
    REMOTE_ANWAEHLEN("RemoteAnwaehlen");

    private final String name;

    Befehl(String name) {
        this.name = name;
    }

    /** Name im CommandEvent / Log. */
    public String bezeichnung() {
        return name;
    }
}
