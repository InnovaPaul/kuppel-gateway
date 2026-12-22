package at.innovametall.orbyx.config;

/**
 * Verhalten der Kuppel-Logik ({@code dome:} in {@code gateway.yaml}).
 *
 * <p>Grundsatz: Alles, was an der echten Anlage noch nicht feststeht, ist hier einstellbar. Fehlende Schalter
 * nehmen den <b>sicheren</b> Wert an (Einschränkung an, Erlaubnis aus); fehlende Zahlen sind ein Config-Fehler.
 */
public record DomeConfig(Befehle befehle, Freigaben freigaben, Drehen drehen, Shutter shutter, Geraete geraete) {

    /** Wer setzt Startbits zurück? */
    public enum Ruecksetzen {
        /** Die SPS setzt das Bit zurück, sobald sie den Befehl übernommen hat (Rücksetzen = Quittung). */
        SPS,
        /** Das Gateway setzt das Bit nach {@code impulsMs} selbst zurück (keine Quittung von der SPS). */
        GATEWAY
    }

    /** Wie werden Licht, Lüfter und Heizung geschaltet? */
    public enum Schaltart {
        /** Das Bit ist der gewünschte Zustand (1 = an, 0 = aus). */
        ZUSTAND,
        /** Ein Impuls auf das Bit schaltet um; das Gateway sendet ihn nur, wenn die Rückmeldung abweicht. */
        UMSCHALTEN
    }

    /** Was meldet ShutterStatus, wenn der Shutter steht, aber weder offen noch zu ist? */
    public enum Zwischenstellung {
        /** ShutterError (4): unklarer Zustand. */
        FEHLER,
        /** ShutterOpen (0): teilweise offen gilt als offen. */
        OFFEN
    }

    /**
     * @param startbitRuecksetzen wer Startbits zurücksetzt (Standard {@code SPS})
     * @param quittungTimeoutMs   so lange wird auf Quittung bzw. Rückmeldung gewartet
     * @param impulsMs            Impulsdauer bei {@code GATEWAY}
     * @param bewegungsstartMs    so lange gilt eine befohlene Bewegung als laufend, bis die SPS sie meldet
     *                            (Alpaca: Slewing bzw. Opening/Closing sofort nach dem Befehl)
     */
    public record Befehle(Ruecksetzen startbitRuecksetzen, Integer quittungTimeoutMs, Integer impulsMs,
                          Integer bewegungsstartMs) {
        public Befehle {
            if (startbitRuecksetzen == null) startbitRuecksetzen = Ruecksetzen.SPS;
        }
    }

    /**
     * Wann Befehle erlaubt sind. Not-Halt und Summenalarm sperren Bewegungen immer (nicht abschaltbar).
     *
     * @param bewegungNurRemote            Drehen/Shutter/Referenzieren nur bei Remote-Betrieb (Standard ja)
     * @param bewegungNurWennBereit        Bewegung nur, wenn die SPS "bereit" meldet (Standard ja)
     * @param geraeteNurRemote             Licht/Lüfter/Heizung nur bei Remote-Betrieb (Standard ja)
     * @param shutterOeffnenNurBeiWetterOk Shutter öffnen nur bei Wetterstation OK (Standard ja; Schließen immer)
     * @param drehenBeiOffenerLuke         Drehen trotz offener Sicherheitsluke (Standard nein)
     * @param shutterBeiOffenerLuke        Shutter fahren trotz offener Sicherheitsluke (Standard nein)
     * @param remoteAnwaehlenErlaubt       Gateway darf Remote-Betrieb anwählen (Standard nein: übernimmt die
     *                                     Kuppel evtl. von jemandem, der vor Ort steht)
     */
    public record Freigaben(Boolean bewegungNurRemote, Boolean bewegungNurWennBereit, Boolean geraeteNurRemote,
                            Boolean shutterOeffnenNurBeiWetterOk, Boolean drehenBeiOffenerLuke,
                            Boolean shutterBeiOffenerLuke, Boolean remoteAnwaehlenErlaubt) {
        public Freigaben {
            bewegungNurRemote = sicher(bewegungNurRemote, true);
            bewegungNurWennBereit = sicher(bewegungNurWennBereit, true);
            geraeteNurRemote = sicher(geraeteNurRemote, true);
            shutterOeffnenNurBeiWetterOk = sicher(shutterOeffnenNurBeiWetterOk, true);
            drehenBeiOffenerLuke = sicher(drehenBeiOffenerLuke, false);
            shutterBeiOffenerLuke = sicher(shutterBeiOffenerLuke, false);
            remoteAnwaehlenErlaubt = sicher(remoteAnwaehlenErlaubt, false);
        }

        /** Alles auf den sicheren Werten. */
        public static Freigaben standard() {
            return new Freigaben(null, null, null, null, null, null, null);
        }
    }

    /**
     * @param homeAzimutGrad          Azimut der Home-Position (für AtHome)
     * @param toleranzGrad            Abweichung, die noch als "dort" gilt (AtHome)
     * @param geschwindigkeitGradProS wird vor jedem Start geschrieben; 0 = nicht schreiben (SPS-Standard)
     */
    public record Drehen(Double homeAzimutGrad, Double toleranzGrad, Double geschwindigkeitGradProS) {
    }

    /**
     * @param zuGrad                  Position "zu"
     * @param offenGrad               Position "offen"
     * @param toleranzGrad            Abweichung, die noch als offen bzw. zu gilt
     * @param zwischenstellung        Meldung bei stehendem Shutter zwischen offen und zu (Standard FEHLER)
     * @param fehlerBeiSummenalarm    ShutterStatus = Fehler, solange ein Summenalarm ansteht (Standard ja)
     */
    public record Shutter(Double zuGrad, Double offenGrad, Double toleranzGrad, Zwischenstellung zwischenstellung,
                          Boolean fehlerBeiSummenalarm) {
        public Shutter {
            if (zwischenstellung == null) zwischenstellung = Zwischenstellung.FEHLER;
            fehlerBeiSummenalarm = sicher(fehlerBeiSummenalarm, true);
        }
    }

    /** @param schaltart Licht, Lüfter, Heizung (Standard ZUSTAND) */
    public record Geraete(Schaltart schaltart) {
        public Geraete {
            if (schaltart == null) schaltart = Schaltart.ZUSTAND;
        }
    }

    public DomeConfig {
        if (freigaben == null) freigaben = Freigaben.standard();
        if (geraete == null) geraete = new Geraete(null);
    }

    private static Boolean sicher(Boolean wert, boolean standard) {
        return wert == null ? standard : wert;
    }
}
