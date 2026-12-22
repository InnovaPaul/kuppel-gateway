package at.innovametall.orbyx.sim;

import at.innovametall.orbyx.plc.VariablenTyp;

import at.innovametall.orbyx.config.ConfigLoader;
import at.innovametall.orbyx.sim.SimConfig.Ausloesung;
import at.innovametall.orbyx.sim.SimConfig.Ruecksetzen;
import at.innovametall.orbyx.sim.SimConfig.ShutterBetrieb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verhalten des Kuppelmodells ohne OPC UA. Werte aus sim/sim.yaml (Drehen 3 °/s, Shutter 0–90° mit 2 °/s). */
class KuppelModellTest {

    private static final double DT = 0.1;

    private SimConfig config;
    private Prozessabbild p;
    private KuppelModell modell;
    private final Set<Stoerung> stoerungen = EnumSet.noneOf(Stoerung.class);

    @BeforeEach
    void aufbauen() throws Exception {
        config = SimConfig.laden(Path.of("sim", "sim.yaml"));
        neu(config);
    }

    private void neu(SimConfig c) throws Exception {
        p = new Prozessabbild();
        new ConfigLoader(name -> null).load(Path.of(c.gatewayConfig())).plc().nodes()
                .forEach((struktur, vars) -> vars.keySet().forEach(v ->
                        p.anlegen(Prozessabbild.schluessel(struktur, v), VariablenTyp.ausName(v))));
        modell = new KuppelModell(c);
        laufen(DT);
    }

    private void laufen(double sekunden) {
        for (int i = 0; i < Math.round(sekunden / DT); i++) {
            modell.takt(p, stoerungen, DT);
        }
    }

    @Test
    void livebitWechseltJedeSekunde() {
        boolean vorher = p.bool(Db.LIVEBIT);
        laufen(1.0);
        assertNotEquals(vorher, p.bool(Db.LIVEBIT));
        laufen(1.0);
        assertEquals(vorher, p.bool(Db.LIVEBIT));
    }

    @Test
    void grundzustandIstBereit() {
        assertTrue(p.bool(Db.BEREIT));
        assertTrue(p.bool(Db.NOT_HALT), "bNotHalt: 1 = OK");
        assertTrue(p.bool(Db.SICHERHEITSLUKE), "bSicherheitsluke: 1 = geschlossen");
        assertTrue(p.bool(Db.WETTERSTATION));
        assertFalse(p.bool(Db.SUMMENALARM));
        assertTrue(p.bool(Db.REMOTE_AKTIV));
    }

    @Test
    void drehtAufSollpositionUndSpsSetztStartbitZurueck() {
        p.setzen(Db.SOLL_POS_DREHEN, 9000);
        p.setzen(Db.IN_START_DREHEN, true);
        laufen(DT);
        assertFalse(p.bool(Db.IN_START_DREHEN), "SPS quittiert durch Zurücksetzen");
        assertTrue(p.bool(Db.ST_DREHEN_BEWEGUNG));
        assertFalse(p.bool(Db.ST_DREHEN_IN_POS));
        assertEquals(300, p.zahl(Db.IST_V_DREHEN), "3 °/s x 100");

        laufen(31);
        assertEquals(9000, p.zahl(Db.IST_POS_DREHEN));
        assertFalse(p.bool(Db.ST_DREHEN_BEWEGUNG));
        assertTrue(p.bool(Db.ST_DREHEN_IN_POS));
        assertTrue(p.bool(Db.IST_DREHEN_IN_POS));
        assertEquals(0, p.zahl(Db.IST_V_DREHEN));
    }

    @Test
    void nimmtDenKuerzestenWegUeberNull() {
        p.setzen(Db.SOLL_POS_DREHEN, 35000);
        p.setzen(Db.IN_START_DREHEN, true);
        laufen(1.0);
        double az = modell.azimut();
        assertTrue(az > 350 && az < 360, "dreht rückwärts über 0°, Azimut " + az);
        laufen(5);
        assertEquals(35000, p.zahl(Db.IST_POS_DREHEN));
    }

    @Test
    void sollgeschwindigkeitWirdUebernommen() {
        p.setzen(Db.SOLL_POS_DREHEN, 1000);
        p.setzen(Db.SOLL_V_DREHEN, 1000);
        p.setzen(Db.IN_START_DREHEN, true);
        laufen(1.1);
        assertEquals(1000, p.zahl(Db.IST_POS_DREHEN), "10 °/s -> nach gut 1 s am Ziel");
    }

    @Test
    void stoppHaeltDrehungAn() {
        p.setzen(Db.SOLL_POS_DREHEN, 18000);
        p.setzen(Db.IN_START_DREHEN, true);
        laufen(2);
        p.setzen(Db.IN_STOPP_DREHEN, true);
        laufen(DT);
        long pos = p.zahl(Db.IST_POS_DREHEN);
        laufen(2);
        assertEquals(pos, p.zahl(Db.IST_POS_DREHEN));
        assertFalse(p.bool(Db.ST_DREHEN_BEWEGUNG));
        assertFalse(p.bool(Db.ST_DREHEN_IN_POS), "angehalten, aber nicht am Ziel");
        assertFalse(p.bool(Db.IN_STOPP_DREHEN));
    }

    @Test
    void shutterOeffnetUndSchliesst() {
        p.setzen(Db.IN_SHUTTER_OPEN, true);
        laufen(DT);
        assertFalse(p.bool(Db.IN_SHUTTER_OPEN));
        assertTrue(p.bool(Db.ST_SHUTTER_BEWEGUNG));
        laufen(46);
        assertEquals(9000, p.zahl(Db.IST_POS_SHUTTER));
        assertTrue(p.bool(Db.ST_SHUTTER_IN_POS));
        assertFalse(p.bool(Db.ST_SHUTTER_BEWEGUNG));

        p.setzen(Db.IN_SHUTTER_CLOSE, true);
        laufen(46);
        assertEquals(0, p.zahl(Db.IST_POS_SHUTTER));
    }

    @Test
    void shutterSollpositionWirdAufGrenzenBegrenzt() {
        p.setzen(Db.SOLL_POS_SHUTTER, 20000);
        p.setzen(Db.SOLL_V_SHUTTER, 3000);
        p.setzen(Db.IN_START_SHUTTER, true);
        laufen(5);
        assertEquals(9000, p.zahl(Db.IST_POS_SHUTTER));
    }

    @Test
    void notHaltStopptSofortUndVerweigertNeueFahrten() {
        p.setzen(Db.SOLL_POS_DREHEN, 18000);
        p.setzen(Db.IN_START_DREHEN, true);
        laufen(2);
        stoerungen.add(Stoerung.NOT_HALT);
        laufen(DT);
        long pos = p.zahl(Db.IST_POS_DREHEN);
        assertFalse(p.bool(Db.ST_DREHEN_BEWEGUNG));
        assertFalse(p.bool(Db.NOT_HALT));
        assertTrue(p.bool(Db.SUMMENALARM));
        assertFalse(p.bool(Db.BEREIT));
        assertEquals(1, p.zahl(Db.ALARMWORD) & 1);

        p.setzen(Db.IN_START_DREHEN, true);
        laufen(1);
        assertEquals(pos, p.zahl(Db.IST_POS_DREHEN), "keine Fahrt bei Not-Halt");
        assertTrue(p.bool(Db.IN_START_DREHEN), "abgelehnter Befehl wird nicht quittiert");
    }

    @Test
    void alarmBleibtBisResetNachBehebung() {
        stoerungen.add(Stoerung.NOT_HALT);
        laufen(DT);
        stoerungen.clear();
        laufen(1);
        assertTrue(p.bool(Db.SUMMENALARM), "Alarm bleibt gespeichert");
        assertFalse(p.bool(Db.BEREIT));

        p.setzen(Db.IN_RESET, true);
        laufen(DT);
        assertFalse(p.bool(Db.SUMMENALARM));
        assertEquals(0, p.zahl(Db.ALARMWORD));
        assertTrue(p.bool(Db.BEREIT));
        assertFalse(p.bool(Db.IN_RESET));
    }

    @Test
    void resetOhneBehebungIstWirkungslos() {
        stoerungen.add(Stoerung.SICHERHEITSLUKE_OFFEN);
        laufen(DT);
        p.setzen(Db.IN_RESET, true);
        laufen(DT);
        assertTrue(p.bool(Db.SUMMENALARM));
        assertFalse(p.bool(Db.SICHERHEITSLUKE));
        assertEquals(2, p.zahl(Db.ALARMWORD) & 2);
    }

    @Test
    void nachResetFaehrtDieKuppelNichtVonSelbstWieder() {
        p.setzen(Db.SOLL_POS_DREHEN, 18000);
        p.setzen(Db.IN_START_DREHEN, true);
        laufen(1);
        stoerungen.add(Stoerung.NOT_HALT);
        laufen(DT);
        stoerungen.clear();
        p.setzen(Db.IN_RESET, true);
        laufen(DT);
        long pos = p.zahl(Db.IST_POS_DREHEN);
        laufen(2);
        assertEquals(pos, p.zahl(Db.IST_POS_DREHEN));
        assertFalse(p.bool(Db.ST_DREHEN_BEWEGUNG));
    }

    @Test
    void localBetriebSperrtBewegungAberNichtLicht() {
        p.setzen(Db.IN_LOCAL, true);
        laufen(DT);
        assertTrue(p.bool(Db.LOCAL_AKTIV));
        assertFalse(p.bool(Db.REMOTE_AKTIV));
        assertFalse(p.bool(Db.BEREIT));

        p.setzen(Db.SOLL_POS_DREHEN, 9000);
        p.setzen(Db.IN_START_DREHEN, true);
        p.setzen(Db.IN_LICHT_KUPPEL_ROT, true);
        laufen(1);
        assertEquals(0, p.zahl(Db.IST_POS_DREHEN));
        assertTrue(p.bool(Db.LICHT_KUPPEL_ROT));

        p.setzen(Db.IN_REMOTE, true);
        laufen(DT);
        assertTrue(p.bool(Db.REMOTE_AKTIV));
        assertTrue(p.bool(Db.BEREIT));
    }

    @Test
    void rueckmeldungenSpiegelnDieBefehle() {
        p.setzen(Db.IN_LUEFTER, true);
        p.setzen(Db.IN_HEIZUNG, true);
        p.setzen(Db.IN_LICHT_KUPPEL_WEISS, true);
        p.setzen(Db.IN_LICHT_CONTAINER_WEISS, true);
        p.setzen(Db.IN_LICHT_CONTAINER_ROT, true);
        laufen(DT);
        assertTrue(p.bool(Db.LUEFTER));
        assertTrue(p.bool(Db.HEIZUNG));
        assertTrue(p.bool(Db.LICHT_KUPPEL_WEISS));
        assertTrue(p.bool(Db.LICHT_CONTAINER_WEISS));
        assertTrue(p.bool(Db.LICHT_CONTAINER_ROT));
        p.setzen(Db.IN_LUEFTER, false);
        laufen(DT);
        assertFalse(p.bool(Db.LUEFTER));
    }

    @Test
    void referenzierenFaehrtHomeUndMeldetReferenziert() {
        p.setzen(Db.SOLL_POS_DREHEN, 600);
        p.setzen(Db.IN_START_DREHEN, true);
        laufen(3);
        p.setzen(Db.IN_REFERENZIEREN, true);
        laufen(DT);
        assertFalse(p.bool(Db.REFERENZIERT), "während der Referenzfahrt nicht referenziert");
        laufen(3);
        assertTrue(p.bool(Db.REFERENZIERT));
        assertEquals(0, p.zahl(Db.IST_POS_DREHEN));
    }

    @Test
    void blockierterAntriebMeldetNachZeitAlarm() {
        stoerungen.add(Stoerung.ANTRIEB_BLOCKIERT);
        p.setzen(Db.SOLL_POS_DREHEN, 9000);
        p.setzen(Db.IN_START_DREHEN, true);
        laufen(5);
        assertEquals(0, p.zahl(Db.IST_POS_DREHEN));
        assertFalse(p.bool(Db.SUMMENALARM), "noch innerhalb der Wartezeit");
        laufen(6);
        assertTrue(p.bool(Db.SUMMENALARM));
        assertEquals(8, p.zahl(Db.ALARMWORD) & 8);
        assertFalse(p.bool(Db.ST_DREHEN_BEWEGUNG));
    }

    @Test
    void wetterstationNichtOkIstNurWarnung() {
        stoerungen.add(Stoerung.WETTERSTATION_NICHT_OK);
        laufen(DT);
        assertFalse(p.bool(Db.WETTERSTATION));
        assertTrue(p.bool(Db.SUMMENWARNUNG));
        assertEquals(1, p.zahl(Db.WARNWORD));
        assertFalse(p.bool(Db.SUMMENALARM));
    }

    @Test
    void eingefrorenesLivebitBleibtStehen() {
        stoerungen.add(Stoerung.LIVEBIT_EINGEFROREN);
        boolean wert = p.bool(Db.LIVEBIT);
        laufen(3);
        assertEquals(wert, p.bool(Db.LIVEBIT));
    }

    @Test
    void handshakeGatewayLaesstStartbitStehen() throws Exception {
        neu(config.mit(Ruecksetzen.GATEWAY, Ausloesung.FLANKE, ShutterBetrieb.START));
        p.setzen(Db.SOLL_POS_DREHEN, 300);
        p.setzen(Db.IN_START_DREHEN, true);
        laufen(2);
        assertTrue(p.bool(Db.IN_START_DREHEN), "SPS setzt nicht zurück");
        assertEquals(300, p.zahl(Db.IST_POS_DREHEN));

        // Ohne neue Flanke keine neue Fahrt
        p.setzen(Db.SOLL_POS_DREHEN, 600);
        laufen(2);
        assertEquals(300, p.zahl(Db.IST_POS_DREHEN));
    }

    @Test
    void zustandsAusloesungFaehrtNachResetWiederLos() throws Exception {
        // Zeigt die Gefahr bei Auslösung "solange 1" ohne Rücksetzen durch die SPS (siehe offene Fragen)
        neu(config.mit(Ruecksetzen.GATEWAY, Ausloesung.ZUSTAND, ShutterBetrieb.START));
        p.setzen(Db.SOLL_POS_DREHEN, 18000);
        p.setzen(Db.IN_START_DREHEN, true);
        laufen(1);
        stoerungen.add(Stoerung.NOT_HALT);
        laufen(DT);
        stoerungen.clear();
        p.setzen(Db.IN_RESET, true);
        laufen(DT);
        p.setzen(Db.IN_RESET, false);
        long pos = p.zahl(Db.IST_POS_DREHEN);
        laufen(1);
        assertNotEquals(pos, p.zahl(Db.IST_POS_DREHEN), "Startbit steht noch auf 1 -> Kuppel fährt wieder los");
    }

    @Test
    void tippbetriebFaehrtNurSolangeBitGesetzt() throws Exception {
        neu(config.mit(Ruecksetzen.SPS, Ausloesung.FLANKE, ShutterBetrieb.TIPPEN));
        p.setzen(Db.IN_SHUTTER_OPEN, true);
        laufen(5);
        assertTrue(p.bool(Db.IN_SHUTTER_OPEN), "im Tippbetrieb wird nicht zurückgesetzt");
        assertTrue(p.bool(Db.ST_SHUTTER_BEWEGUNG));
        p.setzen(Db.IN_SHUTTER_OPEN, false);
        laufen(DT);
        long pos = p.zahl(Db.IST_POS_SHUTTER);
        assertTrue(pos > 900 && pos < 1100, "nach 5 s bei 2 °/s rund 10°: " + pos);
        laufen(2);
        assertEquals(pos, p.zahl(Db.IST_POS_SHUTTER));
        assertFalse(p.bool(Db.ST_SHUTTER_BEWEGUNG));
    }

    @Test
    void temperaturUndFeuchteInZehnteln() {
        assertTrue(Math.abs(p.zahl(Db.TEMPERATUR_OBEN) - 125) <= 1);
        assertTrue(Math.abs(p.zahl(Db.FEUCHTE_UNTEN) - 600) <= 1);
    }

    @Test
    void kuerzesterWeg() {
        assertEquals(-10.0, KuppelModell.kuerzesterWeg(0, 350), 1e-9);
        assertEquals(10.0, KuppelModell.kuerzesterWeg(355, 5), 1e-9);
        assertEquals(180.0, KuppelModell.kuerzesterWeg(0, 180), 1e-9);
    }

    // ---- Bedienpult vor Ort und Ereignisse (Simulator-Webseite) ----------------------------------------

    @Test
    void tippenNurImLocalBetriebUndMitTotmann() {
        modell.tippen(false, 1);
        laufen(1.0);
        assertEquals(0, p.zahl(Db.IST_POS_DREHEN), "Remote: Tipptasten wirkungslos");

        modell.pultLocal();
        laufen(DT);
        assertTrue(p.bool(Db.LOCAL_AKTIV));
        assertFalse(p.bool(Db.BEREIT), "Local = nicht bereit für Fernsteuerung");
        for (int i = 0; i < 10; i++) {
            modell.tippen(false, 1);
            laufen(DT);
        }
        assertTrue(p.bool(Db.ST_DREHEN_BEWEGUNG), "dreht, solange getippt wird");
        long pos = p.zahl(Db.IST_POS_DREHEN);
        assertTrue(pos > 200 && pos < 400, "ca. 1 s mit 3 °/s: " + pos);
        laufen(1.0);
        assertFalse(p.bool(Db.ST_DREHEN_BEWEGUNG), "Totmann: ohne neues Signal Stillstand");
        long danach = p.zahl(Db.IST_POS_DREHEN);
        assertTrue(danach - pos <= 160, "höchstens 0,5 s nachgelaufen: " + (danach - pos));

        modell.tippen(true, 1);
        laufen(DT);
        assertTrue(p.zahl(Db.IST_POS_SHUTTER) > 0, "Shutter tippt auf");
    }

    @Test
    void imLocalBetriebKeineFernsteuerungUndPultSchaltetZurueck() {
        modell.pultLocal();
        laufen(DT);
        p.setzen(Db.SOLL_POS_DREHEN, 9000);
        p.setzen(Db.IN_START_DREHEN, true);
        laufen(1.0);
        assertTrue(p.bool(Db.IN_START_DREHEN), "nicht übernommen = keine Quittung");
        assertEquals(0, p.zahl(Db.IST_POS_DREHEN));
        p.setzen(Db.IN_START_DREHEN, false);
        modell.pultRemote();
        laufen(DT);
        assertTrue(p.bool(Db.REMOTE_AKTIV));
        assertTrue(p.bool(Db.BEREIT));
    }

    @Test
    void tippenStopptBeiAlarm() {
        modell.pultLocal();
        laufen(DT);
        modell.tippen(false, -1);
        laufen(DT);
        stoerungen.add(Stoerung.NOT_HALT);
        laufen(DT);
        long pos = p.zahl(Db.IST_POS_DREHEN);
        modell.tippen(false, -1);
        laufen(0.3);
        assertEquals(pos, p.zahl(Db.IST_POS_DREHEN), "bei Alarm keine Tippfahrt");
        assertFalse(p.bool(Db.ST_DREHEN_BEWEGUNG));
    }

    @Test
    void klemmenderShutterMeldetNachZeitAlarmUndPultQuittiert() {
        stoerungen.add(Stoerung.SHUTTER_KLEMMT);
        p.setzen(Db.IN_SHUTTER_OPEN, true);
        laufen(5);
        assertEquals(0, p.zahl(Db.IST_POS_SHUTTER));
        assertFalse(p.bool(Db.SUMMENALARM));
        laufen(6);
        assertTrue(p.bool(Db.SUMMENALARM));
        assertEquals(16, p.zahl(Db.ALARMWORD) & 16, "Alarm-Bit 4");
        modell.pultQuittieren();
        laufen(DT);
        assertFalse(p.bool(Db.SUMMENALARM), "Shutter steht – quittierbar");
        assertEquals(0, p.zahl(Db.IST_POS_SHUTTER), "kein Wiederanlauf nach dem Quittieren");
        p.setzen(Db.IN_SHUTTER_OPEN, true);
        laufen(11);
        assertTrue(p.bool(Db.SUMMENALARM), "klemmt noch: neuer Fahrversuch -> wieder Alarm");
        stoerungen.remove(Stoerung.SHUTTER_KLEMMT);
        modell.pultQuittieren();
        laufen(DT);
        assertFalse(p.bool(Db.SUMMENALARM));
        p.setzen(Db.IN_SHUTTER_OPEN, true);
        laufen(1);
        assertTrue(p.zahl(Db.IST_POS_SHUTTER) > 0, "frei: fährt wieder");
    }

    @Test
    void blockierterDrehantriebLaesstDenShutterFahren() {
        stoerungen.add(Stoerung.ANTRIEB_BLOCKIERT);
        p.setzen(Db.IN_SHUTTER_OPEN, true);
        laufen(2);
        assertTrue(p.zahl(Db.IST_POS_SHUTTER) > 0);
    }

    @Test
    void spsNeustartStopptAllesUndKostetDieReferenz() {
        p.setzen(Db.SOLL_POS_DREHEN, 9000);
        p.setzen(Db.IN_START_DREHEN, true);
        laufen(1);
        modell.spsNeustart();
        laufen(DT);
        long pos = p.zahl(Db.IST_POS_DREHEN);
        boolean livebit = p.bool(Db.LIVEBIT);
        laufen(2);
        assertEquals(pos, p.zahl(Db.IST_POS_DREHEN), "steht");
        assertEquals(livebit, p.bool(Db.LIVEBIT), "Livebit steht während des Neustarts");
        assertFalse(p.bool(Db.BEREIT));
        assertFalse(p.bool(Db.REFERENZIERT));
        laufen(KuppelModell.NEUSTART_S);
        assertTrue(p.bool(Db.BEREIT), "danach wieder bereit");
        assertFalse(p.bool(Db.REFERENZIERT), "aber nicht referenziert");
        assertEquals(pos, p.zahl(Db.IST_POS_DREHEN), "kein Wiederanlauf");
    }

    @Test
    void referenzVerlierenUndKlimaAendern() {
        modell.referenzVerlieren();
        modell.umgebung(-4.0, null, 95.0, 150.0);
        laufen(DT);
        assertFalse(p.bool(Db.REFERENZIERT));
        assertTrue(Math.abs(p.zahl(Db.TEMPERATUR_OBEN) + 40) <= 1, "-4,0 °C");
        assertTrue(Math.abs(p.zahl(Db.TEMPERATUR_UNTEN) - 100) <= 1, "unverändert 10,0 °C");
        assertTrue(Math.abs(p.zahl(Db.FEUCHTE_UNTEN) - 1000) <= 1, "auf 100 % begrenzt");
    }
}
