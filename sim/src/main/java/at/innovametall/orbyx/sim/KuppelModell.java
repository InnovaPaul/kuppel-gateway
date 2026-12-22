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

    public KuppelModell(SimConfig config) {
        this.config = config;
        this.azimut = normieren(config.drehen().startposition());
        this.azimutZiel = azimut;
        this.referenziert = config.drehen().startReferenziert();
        this.shutterPosition = config.shutter().startposition();
        this.shutterZiel = shutterPosition;
    }

    /** Ein Simulationsschritt über {@code dt} Sekunden (Simulationszeit). */
    public synchronized void takt(Prozessabbild p, Set<Stoerung> stoerungen, double dt) {
        Set<Stoerung> s = stoerungen.isEmpty() ? EnumSet.noneOf(Stoerung.class) : EnumSet.copyOf(stoerungen);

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
        if (befehl(p, Db.IN_RESET)) {
            if (ursachen == 0) {
                alarm = false;
                alarmWord = 0;
                blockiertSeit = 0;
            }
            quittieren(p, Db.IN_RESET);
        }

        // Betriebsart (Flanke laut Spezifikation)
        if (befehl(p, Db.IN_LOCAL)) {
            local = true;
            quittieren(p, Db.IN_LOCAL);
        }
        if (befehl(p, Db.IN_REMOTE)) {
            local = false;
            quittieren(p, Db.IN_REMOTE);
        }

        boolean bewegungErlaubt = !alarm && !local;
        if (!bewegungErlaubt) {
            allesStoppen();
        }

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
        if ((dreht || shutterFaehrt) && blockiert) {
            blockiertSeit += dt;
            if (blockiertSeit >= config.drehen().blockierAlarmNachS()) {
                alarm = true;
                alarmWord |= 1 << Stoerung.ALARM_BIT_BLOCKIERT;
                allesStoppen();
            }
        } else {
            if (dreht) drehenFortschreiben(dt);
            if (shutterFaehrt) shutterFortschreiben(dt);
            if (!blockiert) blockiertSeit = 0;
        }

        ausgaengeSchreiben(p, s);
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

        p.setzen(Db.LIVEBIT, livebit);
        p.setzen(Db.BEREIT, !alarm && !local && notHaltOk && lukeZu);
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

        p.setzen(Db.ST_DREHEN_BEWEGUNG, dreht);
        p.setzen(Db.ST_DREHEN_IN_POS, drehtInPosition);
        p.setzen(Db.IST_DREHEN_BEWEGUNG, dreht);
        p.setzen(Db.IST_DREHEN_IN_POS, drehtInPosition);
        p.setzen(Db.IST_POS_DREHEN, Math.round(azimut * 100));
        p.setzen(Db.IST_V_DREHEN, dreht ? Math.round(drehGeschwindigkeit * 100) : 0);

        p.setzen(Db.ST_SHUTTER_BEWEGUNG, shutterFaehrt);
        p.setzen(Db.ST_SHUTTER_IN_POS, shutterInPosition);
        p.setzen(Db.IST_SHUTTER_BEWEGUNG, shutterFaehrt);
        p.setzen(Db.IST_SHUTTER_IN_POS, shutterInPosition);
        p.setzen(Db.IST_POS_SHUTTER, Math.round(shutterPosition * 100));
        p.setzen(Db.IST_V_SHUTTER, shutterFaehrt ? Math.round(shutterGeschwindigkeit * 100) : 0);

        // Rückmeldungen spiegeln die Befehle
        p.setzen(Db.LUEFTER, p.bool(Db.IN_LUEFTER));
        p.setzen(Db.HEIZUNG, p.bool(Db.IN_HEIZUNG));
        p.setzen(Db.LICHT_KUPPEL_WEISS, p.bool(Db.IN_LICHT_KUPPEL_WEISS));
        p.setzen(Db.LICHT_KUPPEL_ROT, p.bool(Db.IN_LICHT_KUPPEL_ROT));
        p.setzen(Db.LICHT_CONTAINER_WEISS, p.bool(Db.IN_LICHT_CONTAINER_WEISS));
        p.setzen(Db.LICHT_CONTAINER_ROT, p.bool(Db.IN_LICHT_CONTAINER_ROT));

        SimConfig.Umgebung u = config.umgebung();
        p.setzen(Db.TEMPERATUR_OBEN, zehntel(u.temperaturOben()));
        p.setzen(Db.TEMPERATUR_UNTEN, zehntel(u.temperaturUnten()));
        p.setzen(Db.FEUCHTE_OBEN, zehntel(u.feuchteOben()));
        p.setzen(Db.FEUCHTE_UNTEN, zehntel(u.feuchteUnten()));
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
}
