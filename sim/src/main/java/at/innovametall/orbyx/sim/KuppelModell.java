package at.innovametall.orbyx.sim;

import at.innovametall.orbyx.sim.SimConfig.Ausloesung;
import at.innovametall.orbyx.sim.SimConfig.Ruecksetzen;
import at.innovametall.orbyx.sim.SimConfig.ShutterBetrieb;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Verhaltensmodell der Kuppel-SPS an der Schnittstelle (nicht das echte SPS-Programm).
 *
 * <p>Pro Takt: Eingänge ({@code IN_*}) aus dem {@link Prozessabbild} lesen, Befehle auswerten, Bewegungen
 * fortschreiben, Ausgänge ({@code OUT_*}) schreiben. Kennt kein OPC UA und ist dadurch einzeln testbar.
 *
 * <p>Annahmen (offen bei der SPS-Seite, deshalb in {@code sim.yaml} umschaltbar):
 * <ul>
 *   <li>Handshake: Die SPS setzt Start-/Stopp-Bits zurück, sobald sie den Befehl <b>übernommen</b> hat
 *       (Wechsel auf 0 = Quittung). Ein abgelehnter Befehl wird nicht zurückgesetzt.</li>
 *   <li>Auslösung bei steigender Flanke oder solange das Bit 1 ist.</li>
 *   <li>Shutter-Befehle {@code bShutter_open/_close} als Startbefehl oder Tippbetrieb.</li>
 * </ul>
 * Sicherheitsverhalten: Alarm, Not-Halt, offene Luke oder Local-Betrieb stoppen jede Bewegung sofort und lassen
 * keine neue Fahrt zu. Ein Alarm bleibt gespeichert, bis {@code bReset} kommt und keine Ursache mehr ansteht.
 * Licht, Lüfter und Heizung bleiben auch dann schaltbar.
 */
public final class KuppelModell {

    private final SimConfig config;
    private final Random rauschen = new Random(1);
    private final Map<String, Boolean> vorher = new HashMap<>();

    private double livebitZeit;
    private boolean livebit;

    private double azimut;
    private double azimutZiel;
    private double drehGeschwindigkeit;
    private boolean dreht;
    private boolean drehtInPosition = true;
    private boolean referenzFahrt;
    private boolean referenziert;

    private double shutterPosition;
    private double shutterZiel;
    private double shutterGeschwindigkeit;
    private boolean shutterFaehrt;
    private boolean shutterInPosition = true;
    private boolean shutterGetippt;

    private boolean local;
    private boolean alarm;
    private int alarmWord;
    private double blockiertSeit;
    private double klemmtSeit;

    // Bedienpult vor Ort und Ereignisse (Simulator-Webseite): werden im nächsten Takt ausgewertet
    private boolean pultLocal;
    private boolean pultRemote;
    private boolean pultQuittieren;
    private boolean neustartAnfrage;
    private boolean referenzVerlorenAnfrage;
    private int tippDrehen;
    private double tippDrehenRest;
    private int tippShutter;
    private double tippShutterRest;
    private double neustartRest;

    private double temperaturOben;
    private double temperaturUnten;
    private double feuchteOben;
    private double feuchteUnten;

    /** Totmann der Tipptasten: so lange (Sekunden, Echtzeit) fährt die Kuppel nach dem letzten Tastendruck weiter. */
    public static final double TIPP_TOTMANN_S = 0.5;
    /** Dauer eines simulierten SPS-Neustarts (Sekunden, Echtzeit). */
    public static final double NEUSTART_S = 5.0;

    public KuppelModell(SimConfig config) {
        this.config = config;
        this.azimut = normieren(config.drehen().startposition());
        this.azimutZiel = azimut;
        this.referenziert = config.drehen().startReferenziert();
        this.shutterPosition = config.shutter().startposition();
        this.shutterZiel = shutterPosition;
        SimConfig.Umgebung u = config.umgebung();
        this.temperaturOben = u.temperaturOben();
        this.temperaturUnten = u.temperaturUnten();
        this.feuchteOben = u.feuchteOben();
        this.feuchteUnten = u.feuchteUnten();
    }

    // ---- Bedienpult vor Ort und Ereignisse ---------------------------------------------------------

    /** Schlüsselschalter vor Ort auf „Local“: Fernsteuerung gesperrt, Tipptasten frei. */
    public synchronized void pultLocal() {
        pultLocal = true;
    }

    /** Schlüsselschalter vor Ort auf „Remote“. */
    public synchronized void pultRemote() {
        pultRemote = true;
    }

    /** Quittiertaste vor Ort (wirkt wie {@code bReset}: nur wenn keine Ursache mehr ansteht). */
    public synchronized void pultQuittieren() {
        pultQuittieren = true;
    }

    /**
     * Tipptaste Drehen (-1 links, +1 rechts) bzw. Shutter (+1 auf, -1 zu). Nur im Local-Betrieb ohne Alarm.
     * Totmann: die Fahrt endet {@link #TIPP_TOTMANN_S} nach dem letzten Aufruf.
     */
    public synchronized void tippen(boolean shutter, int richtung) {
        int r = Integer.signum(richtung);
        if (shutter) {
            tippShutter = r;
            tippShutterRest = TIPP_TOTMANN_S;
        } else {
            tippDrehen = r;
            tippDrehenRest = TIPP_TOTMANN_S;
        }
    }

    /** SPS-Neustart: Bewegung stoppt, Livebit steht, nicht bereit, danach Drehantrieb nicht mehr referenziert. */
    public synchronized void spsNeustart() {
        neustartAnfrage = true;
    }

    /** Drehantrieb verliert die Referenz (z. B. Geberfehler). */
    public synchronized void referenzVerlieren() {
        referenzVerlorenAnfrage = true;
    }

    /** Klimawerte ändern (z. B. kalte Nacht, Tau); {@code null} = unverändert. */
    public synchronized void umgebung(Double tOben, Double tUnten, Double fOben, Double fUnten) {
        if (tOben != null) temperaturOben = Math.max(-40, Math.min(80, tOben));
        if (tUnten != null) temperaturUnten = Math.max(-40, Math.min(80, tUnten));
        if (fOben != null) feuchteOben = Math.max(0, Math.min(100, fOben));
        if (fUnten != null) feuchteUnten = Math.max(0, Math.min(100, fUnten));
    }

    /** Ein Simulationsschritt über {@code dt} Sekunden (Simulationszeit). */
    public synchronized void takt(Prozessabbild p, Set<Stoerung> stoerungen, double dt) {
        Set<Stoerung> s = stoerungen.isEmpty() ? EnumSet.noneOf(Stoerung.class) : EnumSet.copyOf(stoerungen);
        double echtDt = dt / config.zeitfaktor();

        // SPS-Neustart: währenddessen keine Befehle, keine Bewegung, Livebit steht, nicht bereit
        if (neustartAnfrage) {
            neustartAnfrage = false;
            neustartRest = NEUSTART_S;
            allesStoppen();
            tippDrehen = 0;
            tippShutter = 0;
            referenziert = false;
        }
        if (neustartRest > 0) {
            neustartRest -= echtDt;
            ausgaengeSchreiben(p, s);
            return;
        }
        if (referenzVerlorenAnfrage) {
            referenzVerlorenAnfrage = false;
            referenziert = false;
        }

        // Livebit: wechselt jede Sekunde, außer die SPS "hängt"
        if (!s.contains(Stoerung.LIVEBIT_EINGEFROREN)) {
            livebitZeit += dt;
            while (livebitZeit >= 1.0) {
                livebit = !livebit;
                livebitZeit -= 1.0;
            }
        }

        // Anstehende Ursachen -> gespeicherter Alarm
        int ursachen = 0;
        for (Stoerung st : s) {
            if (st.alarmBit() >= 0) ursachen |= 1 << st.alarmBit();
        }
        if (ursachen != 0) {
            alarm = true;
            alarmWord |= ursachen;
        }

        // Quittieren: nur wenn keine Ursache mehr ansteht
        boolean resetBefehl = befehl(p, Db.IN_RESET);
        if (resetBefehl || pultQuittieren) {
            if (ursachen == 0) {
                alarm = false;
                alarmWord = 0;
                blockiertSeit = 0;
                klemmtSeit = 0;
            }
            if (resetBefehl) quittieren(p, Db.IN_RESET);
            pultQuittieren = false;
        }

        // Betriebsart (Flanke laut Spezifikation) bzw. Schlüsselschalter vor Ort
        if (befehl(p, Db.IN_LOCAL)) {
            local = true;
            quittieren(p, Db.IN_LOCAL);
        }
        if (befehl(p, Db.IN_REMOTE)) {
            local = false;
            quittieren(p, Db.IN_REMOTE);
        }
        if (pultLocal) {
            local = true;
            pultLocal = false;
        }
        if (pultRemote) {
            local = false;
            pultRemote = false;
        }

        boolean bewegungErlaubt = !alarm && !local;
        if (!bewegungErlaubt) {
            allesStoppen();
        }

        // Tipptasten vor Ort: nur Local ohne Alarm, Totmann
        tippDrehenRest -= echtDt;
        tippShutterRest -= echtDt;
        if (tippDrehenRest <= 0 || !local || alarm) tippDrehen = 0;
        if (tippShutterRest <= 0 || !local || alarm) tippShutter = 0;

        // Stopp-Befehle werden immer angenommen
        if (befehl(p, Db.IN_STOPP_DREHEN)) {
            dreht = false;
            referenzFahrt = false;
            quittieren(p, Db.IN_STOPP_DREHEN);
        }
        if (befehl(p, Db.IN_STOPP_SHUTTER)) {
            shutterFaehrt = false;
            shutterGetippt = false;
            quittieren(p, Db.IN_STOPP_SHUTTER);
        }

        // Start-Befehle nur, wenn Bewegung erlaubt ist (sonst kein Zurücksetzen = keine Quittung)
        if (befehl(p, Db.IN_START_DREHEN) && bewegungErlaubt) {
            double v = p.zahl(Db.SOLL_V_DREHEN) / 100.0;
            drehenStarten(p.zahl(Db.SOLL_POS_DREHEN) / 100.0, v > 0 ? v : config.drehen().geschwindigkeit());
            referenzFahrt = false;
            quittieren(p, Db.IN_START_DREHEN);
        }
        if (befehl(p, Db.IN_REFERENZIEREN) && bewegungErlaubt) {
            drehenStarten(config.drehen().homePosition(), config.drehen().geschwindigkeit());
            referenzFahrt = true;
            referenziert = false;
            quittieren(p, Db.IN_REFERENZIEREN);
        }
        if (befehl(p, Db.IN_START_SHUTTER) && bewegungErlaubt) {
            double v = p.zahl(Db.SOLL_V_SHUTTER) / 100.0;
            shutterStarten(p.zahl(Db.SOLL_POS_SHUTTER) / 100.0, v > 0 ? v : config.shutter().geschwindigkeit());
            quittieren(p, Db.IN_START_SHUTTER);
        }
        shutterBefehle(p, bewegungErlaubt);

        // Bewegungen fortschreiben
        boolean blockiert = s.contains(Stoerung.ANTRIEB_BLOCKIERT);
        if ((dreht || tippDrehen != 0) && blockiert) {
            blockiertSeit += dt;
            if (blockiertSeit >= config.drehen().blockierAlarmNachS()) {
                alarm = true;
                alarmWord |= 1 << Stoerung.ALARM_BIT_BLOCKIERT;
                allesStoppen();
                tippDrehen = 0;
            }
        } else {
            if (dreht) drehenFortschreiben(dt);
            if (tippDrehen != 0) {
                azimut = normieren(azimut + tippDrehen * config.drehen().geschwindigkeit() * dt);
                drehtInPosition = false;
            }
            if (!blockiert) blockiertSeit = 0;
        }
        boolean klemmt = s.contains(Stoerung.SHUTTER_KLEMMT);
        if ((shutterFaehrt || tippShutter != 0) && klemmt) {
            klemmtSeit += dt;
            if (klemmtSeit >= config.drehen().blockierAlarmNachS()) {
                alarm = true;
                alarmWord |= 1 << Stoerung.ALARM_BIT_SHUTTER_KLEMMT;
                allesStoppen();
                tippShutter = 0;
            }
        } else {
            if (shutterFaehrt) shutterFortschreiben(dt);
            if (tippShutter != 0) shutterTippen(dt);
            if (!klemmt) klemmtSeit = 0;
        }

        ausgaengeSchreiben(p, s);
    }

    private void shutterTippen(double dt) {
        double auf = config.shutter().positionOffen();
        double zu = config.shutter().positionZu();
        double ziel = tippShutter > 0 ? auf : zu;
        double rest = ziel - shutterPosition;
        double schritt = config.shutter().geschwindigkeit() * dt;
        if (Math.abs(rest) <= schritt) {
            shutterPosition = ziel;
            shutterInPosition = true;
            tippShutter = 0;
        } else {
            shutterPosition += Math.signum(rest) * schritt;
            shutterInPosition = false;
        }
    }

    // ---- Befehle -------------------------------------------------------------------------------------

    /** Liegt für dieses Bit ein Befehl an (je nach Auslösung Flanke oder Zustand)? */
    private boolean befehl(Prozessabbild p, String bit) {
        boolean jetzt = p.bool(bit);
        boolean war = vorher.getOrDefault(bit, false);
        vorher.put(bit, jetzt);
        return config.handshake().ausloesungsArt() == Ausloesung.FLANKE ? jetzt && !war : jetzt;
    }

    /** Befehl übernommen: bei Handshake "sps" setzt die SPS das Bit zurück. */
    private void quittieren(Prozessabbild p, String bit) {
        if (config.handshake().ruecksetzen() == Ruecksetzen.SPS) {
            p.setzen(bit, false);
            vorher.put(bit, false);
        }
    }

    private void shutterBefehle(Prozessabbild p, boolean bewegungErlaubt) {
        double offen = config.shutter().positionOffen();
        double zu = config.shutter().positionZu();
        double v = config.shutter().geschwindigkeit();
        if (config.shutter().betriebsArt() == ShutterBetrieb.TIPPEN) {
            // Fährt nur, solange genau eines der Bits 1 ist; nie von der SPS zurückgesetzt
            boolean auf = p.bool(Db.IN_SHUTTER_OPEN);
            boolean ab = p.bool(Db.IN_SHUTTER_CLOSE);
            if (bewegungErlaubt && auf != ab) {
                shutterStarten(auf ? offen : zu, v);
                shutterGetippt = true;
            } else if (shutterGetippt) {
                shutterFaehrt = false;
                shutterGetippt = false;
            }
            return;
        }
        if (befehl(p, Db.IN_SHUTTER_OPEN) && bewegungErlaubt) {
            shutterStarten(offen, v);
            quittieren(p, Db.IN_SHUTTER_OPEN);
        }
        if (befehl(p, Db.IN_SHUTTER_CLOSE) && bewegungErlaubt) {
            shutterStarten(zu, v);
            quittieren(p, Db.IN_SHUTTER_CLOSE);
        }
    }

    private void drehenStarten(double ziel, double geschwindigkeit) {
        azimutZiel = normieren(ziel);
        drehGeschwindigkeit = geschwindigkeit;
        dreht = true;
        drehtInPosition = false;
    }

    private void shutterStarten(double ziel, double geschwindigkeit) {
        double min = Math.min(config.shutter().positionZu(), config.shutter().positionOffen());
        double max = Math.max(config.shutter().positionZu(), config.shutter().positionOffen());
        shutterZiel = Math.max(min, Math.min(max, ziel));
        shutterGeschwindigkeit = geschwindigkeit;
        shutterFaehrt = true;
        shutterInPosition = false;
    }

    private void allesStoppen() {
        dreht = false;
        referenzFahrt = false;
        shutterFaehrt = false;
        shutterGetippt = false;
    }

    // ---- Bewegung ------------------------------------------------------------------------------------

    private void drehenFortschreiben(double dt) {
        double rest = kuerzesterWeg(azimut, azimutZiel);
        double schritt = drehGeschwindigkeit * dt;
        if (Math.abs(rest) <= schritt) {
            azimut = azimutZiel;
            dreht = false;
            drehtInPosition = true;
            if (referenzFahrt) {
                referenzFahrt = false;
                referenziert = true;
            }
        } else {
            azimut = normieren(azimut + Math.signum(rest) * schritt);
        }
    }

    private void shutterFortschreiben(double dt) {
        double rest = shutterZiel - shutterPosition;
        double schritt = shutterGeschwindigkeit * dt;
        if (Math.abs(rest) <= schritt) {
            shutterPosition = shutterZiel;
            shutterFaehrt = false;
            shutterInPosition = true;
        } else {
            shutterPosition += Math.signum(rest) * schritt;
        }
    }

    /** Vorzeichenbehafteter kürzester Weg von {@code von} nach {@code nach} in Grad, Bereich (-180, 180]. */
    static double kuerzesterWeg(double von, double nach) {
        double d = normieren(nach - von);
        return d > 180.0 ? d - 360.0 : d;
    }

    static double normieren(double grad) {
        double g = grad % 360.0;
        return g < 0 ? g + 360.0 : g;
    }

    // ---- Ausgänge ------------------------------------------------------------------------------------

    private void ausgaengeSchreiben(Prozessabbild p, Set<Stoerung> s) {
        boolean notHaltOk = !s.contains(Stoerung.NOT_HALT);
        boolean lukeZu = !s.contains(Stoerung.SICHERHEITSLUKE_OFFEN);
        boolean wetterOk = !s.contains(Stoerung.WETTERSTATION_NICHT_OK);

        boolean neustart = neustartRest > 0;
        boolean drehtJetzt = dreht || tippDrehen != 0;
        boolean shutterJetzt = shutterFaehrt || tippShutter != 0;

        p.setzen(Db.LIVEBIT, livebit);
        p.setzen(Db.BEREIT, !neustart && !alarm && !local && notHaltOk && lukeZu);
        p.setzen(Db.SUMMENALARM, alarm);
        p.setzen(Db.SUMMENWARNUNG, !wetterOk);
        p.setzen(Db.ALARMWORD, alarmWord);
        p.setzen(Db.WARNWORD, wetterOk ? 0 : 1 << Stoerung.WARN_BIT_WETTER);
        p.setzen(Db.NOT_HALT, notHaltOk);
        p.setzen(Db.SICHERHEITSLUKE, lukeZu);
        p.setzen(Db.WETTERSTATION, wetterOk);
        p.setzen(Db.LOCAL_AKTIV, local);
        p.setzen(Db.REMOTE_AKTIV, !local);
        p.setzen(Db.REFERENZIERT, referenziert);

        double vDrehen = dreht ? drehGeschwindigkeit : config.drehen().geschwindigkeit();
        double vShutter = shutterFaehrt ? shutterGeschwindigkeit : config.shutter().geschwindigkeit();
        p.setzen(Db.ST_DREHEN_BEWEGUNG, drehtJetzt);
        p.setzen(Db.ST_DREHEN_IN_POS, drehtInPosition);
        p.setzen(Db.IST_DREHEN_BEWEGUNG, drehtJetzt);
        p.setzen(Db.IST_DREHEN_IN_POS, drehtInPosition);
        p.setzen(Db.IST_POS_DREHEN, Math.round(azimut * 100));
        p.setzen(Db.IST_V_DREHEN, drehtJetzt ? Math.round(vDrehen * 100) : 0);

        p.setzen(Db.ST_SHUTTER_BEWEGUNG, shutterJetzt);
        p.setzen(Db.ST_SHUTTER_IN_POS, shutterInPosition);
        p.setzen(Db.IST_SHUTTER_BEWEGUNG, shutterJetzt);
        p.setzen(Db.IST_SHUTTER_IN_POS, shutterInPosition);
        p.setzen(Db.IST_POS_SHUTTER, Math.round(shutterPosition * 100));
        p.setzen(Db.IST_V_SHUTTER, shutterJetzt ? Math.round(vShutter * 100) : 0);

        // Rückmeldungen spiegeln die Befehle
        p.setzen(Db.LUEFTER, p.bool(Db.IN_LUEFTER));
        p.setzen(Db.HEIZUNG, p.bool(Db.IN_HEIZUNG));
        p.setzen(Db.LICHT_KUPPEL_WEISS, p.bool(Db.IN_LICHT_KUPPEL_WEISS));
        p.setzen(Db.LICHT_KUPPEL_ROT, p.bool(Db.IN_LICHT_KUPPEL_ROT));
        p.setzen(Db.LICHT_CONTAINER_WEISS, p.bool(Db.IN_LICHT_CONTAINER_WEISS));
        p.setzen(Db.LICHT_CONTAINER_ROT, p.bool(Db.IN_LICHT_CONTAINER_ROT));

        p.setzen(Db.TEMPERATUR_OBEN, zehntel(temperaturOben));
        p.setzen(Db.TEMPERATUR_UNTEN, zehntel(temperaturUnten));
        p.setzen(Db.FEUCHTE_OBEN, zehntel(feuchteOben));
        p.setzen(Db.FEUCHTE_UNTEN, zehntel(feuchteUnten));
    }

    /** Wert x 10 mit leichtem Rauschen (±0,1). */
    private long zehntel(double wert) {
        return Math.round(wert * 10 + (rauschen.nextInt(3) - 1));
    }

    // ---- Zustand für Tests ---------------------------------------------------------------------------

    public synchronized double azimut() {
        return azimut;
    }

    public synchronized double shutterPosition() {
        return shutterPosition;
    }

    public synchronized boolean alarm() {
        return alarm;
    }

    /** Zusätzlicher Zustand für die Webseite (was nicht im DB steht). */
    public synchronized Map<String, Object> anzeige() {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("azimut", azimut);
        m.put("shutter", shutterPosition);
        m.put("shutterZu", config.shutter().positionZu());
        m.put("shutterOffen", config.shutter().positionOffen());
        m.put("homeAzimut", config.drehen().homePosition());
        m.put("local", local);
        m.put("tippDrehen", tippDrehen);
        m.put("tippShutter", tippShutter);
        m.put("neustartRestS", Math.max(0, neustartRest));
        m.put("referenzFahrt", referenzFahrt);
        m.put("zeitfaktor", config.zeitfaktor());
        m.put("handshake", config.handshake().startbitsRuecksetzen() + "/" + config.handshake().ausloesung());
        return m;
    }
}
