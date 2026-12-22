package at.innovametall.orbyx.dome;

/** Schaltbare Geräte der Kuppel mit Befehlsbit (IN_Steuerung) und Rückmeldung (OUT_Status). */
public enum Geraet {
    LICHT_KUPPEL_WEISS("Licht Kuppel weiß", "IN_Steuerung.bLichtKuppelWeißEinAus", "OUT_Status.bLichtKuppelWeiß"),
    LICHT_KUPPEL_ROT("Licht Kuppel rot", "IN_Steuerung.bLichtKuppelRotEinAus", "OUT_Status.bLichtKuppelRot"),
    LICHT_CONTAINER_WEISS("Licht Container weiß", "IN_Steuerung.bLichtContainerWeißEinAus",
            "OUT_Status.bLichtContainerWeiß"),
    LICHT_CONTAINER_ROT("Licht Container rot", "IN_Steuerung.bLichtContainerRotEinAus",
            "OUT_Status.bLichtContainerRot"),
    LUEFTER("Lüfter", "IN_Steuerung.bLüfterEin", "OUT_Status.bLüfterEin/Aus"),
    HEIZUNG("Heizung", "IN_Steuerung.bHeizungEin", "OUT_Status.bHeizungEin/Aus");

    private final String bezeichnung;
    private final String befehl;
    private final String rueckmeldung;

    Geraet(String bezeichnung, String befehl, String rueckmeldung) {
        this.bezeichnung = bezeichnung;
        this.befehl = befehl;
        this.rueckmeldung = rueckmeldung;
    }

    public String bezeichnung() {
        return bezeichnung;
    }

    String befehl() {
        return befehl;
    }

    String rueckmeldung() {
        return rueckmeldung;
    }
}
