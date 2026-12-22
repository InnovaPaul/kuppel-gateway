package at.innovametall.orbyx.dome;

import at.innovametall.orbyx.config.DomeConfig;
import at.innovametall.orbyx.config.DomeConfig.Befehle;
import at.innovametall.orbyx.config.DomeConfig.Freigaben;
import at.innovametall.orbyx.config.DomeConfig.Ruecksetzen;
import at.innovametall.orbyx.config.DomeConfig.Schaltart;
import at.innovametall.orbyx.config.DomeConfig.Zwischenstellung;
import at.innovametall.orbyx.dome.BefehlErgebnis.Fehlerart;
import at.innovametall.orbyx.dome.BefehlErgebnis.Status;
import at.innovametall.orbyx.plc.FakeSps;
import at.innovametall.orbyx.plc.SpsBeobachter;
import at.innovametall.orbyx.plc.SpsZustand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Kuppel-Logik gegen eine SPS-Attrappe: Einheiten, ShutterStatus, Freigaben, Handshake, Geräte. */
class KuppelTest {

    private static final Auftraggeber TEST = Auftraggeber.von("test");

    private FakeSps sps;

    @BeforeEach
    void gesundeAnlage() {
        sps = new FakeSps();
        for (Geraet g : Geraet.values()) {
            sps.rueckmeldung(g.befehl(), g.rueckmeldung()).wert(g.befehl(), false).wert(g.rueckmeldung(), false);
        }
        for (String bit : List.of(Db.START_DREHEN, Db.STOPP_DREHEN, Db.STOPP_SHUTTER, Db.REFERENZIEREN,
                Db.SHUTTER_OPEN, Db.SHUTTER_CLOSE, Db.RESET, Db.LOCAL_ANWAEHLEN, Db.REMOTE_ANWAEHLEN)) {
            sps.wert(bit, false);
        }
        sps.wert(Db.NOT_HALT, true).wert(Db.SUMMENALARM, false).wert(Db.SUMMENWARNUNG, false)
                .wert(Db.SICHERHEITSLUKE, true).wert(Db.WETTERSTATION, true)
                .wert(Db.REMOTE_AKTIV, true).wert(Db.LOCAL_AKTIV, false).wert(Db.BEREIT, true)
                .wert(Db.REFERENZIERT, true).wert(Db.DREHEN_BEWEGUNG, false).wert(Db.SHUTTER_BEWEGUNG, false)
                .wert(Db.IST_POS_DREHEN, 0).wert(Db.IST_POS_SHUTTER, 0)
                .zustand(SpsZustand.VERBUNDEN);
    }

    private static DomeConfig cfg(Ruecksetzen r, Schaltart s, Freigaben f, Zwischenstellung z) {
        return new DomeConfig(new Befehle(r, 300, 50, 1000), f, new DomeConfig.Drehen(0.0, 0.5, 3.0),
                new DomeConfig.Shutter(0.0, 90.0, 1.0, z, null), new DomeConfig.Geraete(s));
    }

    private static DomeConfig standard() {
        return cfg(Ruecksetzen.SPS, Schaltart.ZUSTAND, Freigaben.standard(), null);
    }

    private static Freigaben freigaben(Boolean nurRemote, Boolean geraeteNurRemote, Boolean drehenLuke,
                                       Boolean remoteAnwaehlen) {
        return new Freigaben(nurRemote, null, geraeteNurRemote, null, drehenLuke, null, remoteAnwaehlen);
    }

    private Kuppel kuppel(DomeConfig c) {
        return new Kuppel(sps, c, false, Map.of());
    }

    private Kuppel kuppel() {
        return kuppel(standard());
    }

    private static void abgelehnt(BefehlErgebnis e, Fehlerart art, String grundEnthaelt) {
        assertEquals(Status.ABGELEHNT, e.status(), e.toString());
        assertEquals(art, e.fehlerart(), e.toString());
        assertTrue(e.grund().contains(grundEnthaelt), e.grund());
        assertTrue(e.geschrieben().isEmpty(), "abgelehnt = nichts geschrieben");
    }

    // ---- Status ------------------------------------------------------------------------------------

    @Test
    void statusInEchtenEinheiten() {
        sps.wert(Db.IST_POS_DREHEN, 18050).wert(Db.IST_POS_SHUTTER, 9000).wert(Db.TEMPERATUR_OBEN, 125)
                .wert(Db.FEUCHTE_UNTEN, 553).wert(Db.ALARMWORD, 5);
        KuppelStatus s = kuppel().status();
        assertTrue(s.gueltig());
        assertEquals(180.5, s.azimutGrad());
        assertEquals(90.0, s.shutterGrad());
        assertEquals(12.5, s.temperaturObenC());
        assertEquals(55.3, s.feuchteUntenProzent(), 1e-9);
        assertEquals(5, s.alarmWord());
        assertEquals(ShutterStatus.OFFEN, s.shutterStatus());
        assertFalse(s.slewing());
        assertEquals(false, s.notHaltAusgeloest());
        assertEquals(false, s.lukeOffen());
        assertNull(s.temperaturUntenC(), "unbekannt bleibt null");
    }

    @Test
    void azimutWirdAuf0Bis360Normiert() {
        sps.wert(Db.IST_POS_DREHEN, -9000);
        assertEquals(270.0, kuppel().status().azimutGrad());
        sps.wert(Db.IST_POS_DREHEN, 36000);
        assertEquals(0.0, kuppel().status().azimutGrad());
    }

    @Test
    void atHomeNurReferenziertStehendUndInToleranz() {
        Kuppel k = kuppel();
        sps.wert(Db.IST_POS_DREHEN, 30);
        assertTrue(k.status().atHome());
        sps.wert(Db.IST_POS_DREHEN, 35980); // 359,8° liegt 0,2° neben 0°
        assertTrue(k.status().atHome());
        sps.wert(Db.IST_POS_DREHEN, 100);
        assertFalse(k.status().atHome(), "1° daneben");
        sps.wert(Db.IST_POS_DREHEN, 0).wert(Db.DREHEN_BEWEGUNG, true);
        assertFalse(k.status().atHome(), "in Bewegung");
        assertTrue(k.status().slewing());
        sps.wert(Db.DREHEN_BEWEGUNG, false).wert(Db.REFERENZIERT, false);
        assertFalse(k.status().atHome(), "nicht referenziert");
    }

    @Test
    void shutterStatusOffenZuZwischenstellungAlarmUndUngueltig() {
        Kuppel k = kuppel();
        assertEquals(ShutterStatus.ZU, k.status().shutterStatus());
        sps.wert(Db.IST_POS_SHUTTER, 8950);
        assertEquals(ShutterStatus.OFFEN, k.status().shutterStatus(), "89,5° liegt in der Toleranz");
        sps.wert(Db.IST_POS_SHUTTER, 4500);
        assertEquals(ShutterStatus.FEHLER, k.status().shutterStatus(), "Zwischenstellung = Fehler (Standard)");
        assertEquals(ShutterStatus.OFFEN,
                kuppel(cfg(Ruecksetzen.SPS, Schaltart.ZUSTAND, Freigaben.standard(), Zwischenstellung.OFFEN))
                        .status().shutterStatus(), "Zwischenstellung = offen per Config");

        sps.wert(Db.IST_POS_SHUTTER, 0).wert(Db.SUMMENALARM, true);
        assertEquals(ShutterStatus.FEHLER, k.status().shutterStatus(), "Summenalarm");
        sps.wert(Db.SUMMENALARM, false).zustand(SpsZustand.LIVEBIT_AUSGEFALLEN);
        assertEquals(ShutterStatus.FEHLER, k.status().shutterStatus(), "ungültige Verbindung");
        assertEquals(4, k.status().shutterStatus().alpacaWert());
    }

    @Test
    void shutterRichtungAusBefehlUndAusPositionsaenderung() {
        Kuppel k = kuppel();
        sps.wert(Db.SHUTTER_BEWEGUNG, true);
        assertEquals(ShutterStatus.FEHLER, k.status().shutterStatus(), "Bewegung, Richtung unbekannt");

        sps.wert(Db.SHUTTER_BEWEGUNG, false);
        assertTrue(k.openShutter(TEST).ok());
        sps.wert(Db.SHUTTER_BEWEGUNG, true);
        assertEquals(ShutterStatus.OEFFNET, k.status().shutterStatus());

        // Jemand fährt vor Ort zurück: die Positionsänderung zählt
        sps.wert(Db.IST_POS_SHUTTER, 3000).wert(Db.IST_POS_SHUTTER, 2900);
        assertEquals(ShutterStatus.SCHLIESST, k.status().shutterStatus());
        sps.wert(Db.IST_POS_SHUTTER, 3100);
        assertEquals(ShutterStatus.OEFFNET, k.status().shutterStatus());
    }

    // ---- Befehle: Ablauf -------------------------------------------------------------------------------

    @Test
    void slewSchreibtGeschwindigkeitSollwertUndDannStartbit() {
        BefehlErgebnis e = kuppel().slewToAzimuth(180.0, TEST);
        assertEquals(Status.AUSGEFUEHRT, e.status(), e.toString());
        assertEquals(List.of("IN_SollwerteDrehen.iGeschwindigkeitDrehen=300",
                "IN_SollwerteDrehen.diPositionDrehen=18000",
                "IN_Steuerung.bStartPositionierungDrehen=true"), sps.geschrieben());
        assertEquals(Map.of("azimuth", 180.0), e.parameter());
        assertEquals(3, e.geschrieben().size());
    }

    @Test
    void azimutKnappUnter360WirdZu0() {
        assertTrue(kuppel().slewToAzimuth(359.996, TEST).ok());
        assertTrue(sps.geschrieben().contains("IN_SollwerteDrehen.diPositionDrehen=0"), sps.geschrieben().toString());
    }

    @Test
    void ungueltigerAzimutWirdAbgelehnt() {
        Kuppel k = kuppel();
        for (double az : new double[]{-0.01, 360.0, Double.NaN, Double.POSITIVE_INFINITY}) {
            abgelehnt(k.slewToAzimuth(az, TEST), Fehlerart.UNGUELTIGER_WERT, "Azimut");
        }
        assertTrue(sps.geschrieben().isEmpty());
    }

    @Test
    void ohneQuittungFehlerUndBefehlZurueckgenommenNichtWiederholt() {
        sps.quittiert(false);
        BefehlErgebnis e = kuppel().slewToAzimuth(90.0, TEST);
        assertEquals(Status.FEHLER, e.status());
        assertEquals(Fehlerart.SPS_FEHLER, e.fehlerart());
        assertTrue(e.grund().contains("Keine Quittung") && e.grund().contains("zurückgenommen"), e.grund());
        assertEquals(1, sps.geschrieben().stream().filter(w -> w.equals(Db.START_DREHEN + "=true")).count(),
                "nie wiederholt");
        assertEquals(Db.START_DREHEN + "=false", sps.geschrieben().getLast(), "zurückgenommen");
        assertEquals(false, sps.gelesen(Db.START_DREHEN));
    }

    @Test
    void startbitStehtNochAuf1_vorigerBefehlUnquittiert() {
        sps.wert(Db.START_DREHEN, true);
        abgelehnt(kuppel().slewToAzimuth(90.0, TEST), Fehlerart.UNGUELTIGE_OPERATION, "nicht quittiert");
        assertTrue(sps.geschrieben().isEmpty());
    }

    @Test
    void schreibfehlerBeimSollwert_startbitWirdNichtGesetzt() {
        sps.schreibfehler(Db.SOLL_POS_DREHEN);
        BefehlErgebnis e = kuppel().slewToAzimuth(90.0, TEST);
        assertEquals(Status.FEHLER, e.status());
        assertFalse(sps.geschrieben().contains(Db.START_DREHEN + "=true"));
    }

    @Test
    void handshakeGatewaySetztStartbitSelbstZurueck() {
        sps.quittiert(false);
        Kuppel k = kuppel(cfg(Ruecksetzen.GATEWAY, Schaltart.ZUSTAND, Freigaben.standard(), null));
        assertTrue(k.findHome(TEST).ok());
        assertEquals(List.of(Db.REFERENZIEREN + "=true", Db.REFERENZIEREN + "=false"), sps.geschrieben());
    }

    @Test
    void shutterBefehleNutzenOpenUndCloseBit() {
        Kuppel k = kuppel();
        assertTrue(k.openShutter(TEST).ok());
        assertTrue(k.closeShutter(TEST).ok());
        assertEquals(List.of(Db.SHUTTER_OPEN + "=true", Db.SHUTTER_CLOSE + "=true"), sps.geschrieben());
    }

    @Test
    void bewegungGiltSofortNachDemBefehlAlsLaufend() throws Exception {
        Kuppel k = kuppel(); // Fake-SPS meldet nie eine Bewegung; Fenster 1000 ms
        assertTrue(k.slewToAzimuth(90, TEST).ok());
        assertTrue(k.status().slewing(), "Slewing sofort nach SlewToAzimuth");
        assertFalse(k.status().atHome());
        assertTrue(k.abortSlew(TEST).ok());
        assertFalse(k.status().slewing(), "nach AbortSlew nicht mehr");

        assertTrue(k.slewToAzimuth(0.2, TEST).ok());
        assertFalse(k.status().slewing(), "Ziel liegt in der Toleranz: nichts zu fahren");

        assertTrue(k.openShutter(TEST).ok());
        assertEquals(ShutterStatus.OEFFNET, k.status().shutterStatus(), "Opening sofort nach OpenShutter");
        sps.wert(Db.NOT_HALT, false);
        assertFalse(k.status().slewing(), "bei Not-Halt läuft nichts an");
        sps.wert(Db.NOT_HALT, true);
        Thread.sleep(1100);
        assertFalse(k.status().slewing(), "Fenster abgelaufen, SPS hat nie eine Bewegung gemeldet");
        assertEquals(ShutterStatus.ZU, k.status().shutterStatus());

        sps.wert(Db.IST_POS_SHUTTER, 9000);
        assertTrue(k.openShutter(TEST).ok());
        assertEquals(ShutterStatus.OFFEN, k.status().shutterStatus(), "schon offen: bleibt offen");
    }

    // ---- Befehle: Sicherheit ----------------------------------------------------------------------------

    @Test
    void nurLeseModusLehntAllesAb() {
        Kuppel k = new Kuppel(sps, standard(), true, Map.of());
        List<Function<Kuppel, BefehlErgebnis>> befehle = List.of(
                x -> x.slewToAzimuth(10, TEST), x -> x.abortSlew(TEST), x -> x.findHome(TEST),
                x -> x.openShutter(TEST), x -> x.closeShutter(TEST), x -> x.reset(TEST),
                x -> x.localAnwaehlen(TEST), x -> x.remoteAnwaehlen(TEST),
                x -> x.schalten(Geraet.LUEFTER, true, TEST));
        for (var b : befehle) abgelehnt(b.apply(k), Fehlerart.UNGUELTIGE_OPERATION, "Nur-Lese-Modus");
        assertTrue(sps.geschrieben().isEmpty());
    }

    @Test
    void ohneGueltigeVerbindungNotConnected() {
        sps.zustand(SpsZustand.LIVEBIT_AUSGEFALLEN);
        Kuppel k = kuppel();
        abgelehnt(k.slewToAzimuth(10, TEST), Fehlerart.NICHT_VERBUNDEN, "LIVEBIT_AUSGEFALLEN");
        abgelehnt(k.abortSlew(TEST), Fehlerart.NICHT_VERBUNDEN, "Verbindung");
        abgelehnt(k.schalten(Geraet.HEIZUNG, true, TEST), Fehlerart.NICHT_VERBUNDEN, "Verbindung");
        assertTrue(sps.geschrieben().isEmpty());
    }

    @Test
    void sperrenFuerBewegung() {
        record Fall(String schluessel, Object wert, String grund) {
        }
        List<Fall> faelle = List.of(
                new Fall(Db.NOT_HALT, false, "Not-Halt"),
                new Fall(Db.NOT_HALT, null, "Not-Halt"),           // unbekannt = nicht in Ordnung
                new Fall(Db.SUMMENALARM, true, "Summenalarm"),
                new Fall(Db.SICHERHEITSLUKE, false, "Sicherheitsluke"),
                new Fall(Db.REMOTE_AKTIV, false, "Remote"),
                new Fall(Db.BEREIT, false, "bereit"));
        for (Fall f : faelle) {
            gesundeAnlage();
            sps.wert(f.schluessel(), f.wert());
            Kuppel k = kuppel();
            abgelehnt(k.slewToAzimuth(10, TEST), Fehlerart.UNGUELTIGE_OPERATION, f.grund());
            abgelehnt(k.findHome(TEST), Fehlerart.UNGUELTIGE_OPERATION, f.grund());
            abgelehnt(k.openShutter(TEST), Fehlerart.UNGUELTIGE_OPERATION, f.grund());
            abgelehnt(k.closeShutter(TEST), Fehlerart.UNGUELTIGE_OPERATION, f.grund());
            assertTrue(sps.geschrieben().isEmpty(), f.toString());
        }
    }

    @Test
    void freigabenPerConfigAbschaltbar() {
        sps.wert(Db.REMOTE_AKTIV, false).wert(Db.SICHERHEITSLUKE, false);
        Kuppel k = kuppel(cfg(Ruecksetzen.SPS, Schaltart.ZUSTAND, freigaben(false, null, true, null), null));
        assertTrue(k.slewToAzimuth(10, TEST).ok(), "Drehen trotz Local und offener Luke erlaubt");
        abgelehnt(k.openShutter(TEST), Fehlerart.UNGUELTIGE_OPERATION, "Sicherheitsluke");
    }

    @Test
    void wetterSperrtNurDasOeffnen() {
        sps.wert(Db.WETTERSTATION, false);
        Kuppel k = kuppel();
        abgelehnt(k.openShutter(TEST), Fehlerart.UNGUELTIGE_OPERATION, "Wetterstation");
        assertTrue(k.closeShutter(TEST).ok());
        assertTrue(k.slewToAzimuth(10, TEST).ok());
    }

    @Test
    void abortSlewTrotzNotHaltAlarmUndLocal() {
        sps.wert(Db.NOT_HALT, false).wert(Db.SUMMENALARM, true).wert(Db.REMOTE_AKTIV, false);
        BefehlErgebnis e = kuppel().abortSlew(TEST);
        assertEquals(Status.AUSGEFUEHRT, e.status(), e.toString());
        assertEquals(List.of(Db.STOPP_DREHEN + "=true", Db.STOPP_SHUTTER + "=true"), sps.geschrieben());
    }

    @Test
    void abortSlewVersuchtBeideStoppsAuchWennEinerScheitert() {
        sps.schreibfehler(Db.STOPP_DREHEN);
        BefehlErgebnis e = kuppel().abortSlew(TEST);
        assertEquals(Status.FEHLER, e.status());
        assertTrue(e.grund().contains("Shutter angehalten"), e.grund());
        assertTrue(sps.geschrieben().contains(Db.STOPP_SHUTTER + "=true"));
    }

    @Test
    void resetLocalRemote() {
        sps.wert(Db.SUMMENALARM, true).wert(Db.NOT_HALT, false);
        Kuppel k = kuppel();
        assertTrue(k.reset(TEST).ok(), "Reset gerade bei Alarm");
        assertTrue(k.localAnwaehlen(TEST).ok());
        abgelehnt(k.remoteAnwaehlen(TEST), Fehlerart.UNGUELTIGE_OPERATION, "remoteAnwaehlenErlaubt");
        assertTrue(kuppel(cfg(Ruecksetzen.SPS, Schaltart.ZUSTAND, freigaben(null, null, null, true), null))
                .remoteAnwaehlen(TEST).ok());
    }

    // ---- Geräte ------------------------------------------------------------------------------------

    @Test
    void geraetSchaltenMitRueckmeldung() {
        Kuppel k = kuppel();
        BefehlErgebnis e = k.schalten(Geraet.LICHT_KUPPEL_ROT, true, TEST);
        assertTrue(e.ok(), e.toString());
        assertEquals(List.of("IN_Steuerung.bLichtKuppelRotEinAus=true"), sps.geschrieben());
        assertEquals(true, k.status().geraete().get(Geraet.LICHT_KUPPEL_ROT));
    }

    @Test
    void geraetOhneRueckmeldungFehlerOhneWiederholung() {
        sps.rueckmeldungAktiv(false);
        BefehlErgebnis e = kuppel().schalten(Geraet.LUEFTER, true, TEST);
        assertEquals(Status.FEHLER, e.status());
        assertTrue(e.grund().contains("Keine Rückmeldung"), e.grund());
        assertEquals(1, sps.geschrieben().size());
    }

    @Test
    void geraeteImLocalBetriebNurWennFreigegeben() {
        sps.wert(Db.REMOTE_AKTIV, false);
        abgelehnt(kuppel().schalten(Geraet.HEIZUNG, true, TEST), Fehlerart.UNGUELTIGE_OPERATION, "Remote");
        assertTrue(kuppel(cfg(Ruecksetzen.SPS, Schaltart.ZUSTAND, freigaben(null, false, null, null), null))
                .schalten(Geraet.HEIZUNG, true, TEST).ok());
    }

    @Test
    void geraetUmschaltenNurWennRueckmeldungAbweicht() {
        // "SPS", die bei einem Impuls auf das Befehlsbit das Licht umschaltet (Bit wird quittiert)
        sps = new FakeSps();
        gesundeAnlageOhneSpiegel();
        Geraet g = Geraet.LICHT_CONTAINER_WEISS;
        sps.beobachten(new SpsBeobachter() {
            @Override
            public void wertGeaendert(String schluessel, Object wert) {
                if (schluessel.equals(g.befehl()) && Boolean.TRUE.equals(wert)) {
                    sps.wert(g.rueckmeldung(), !Boolean.TRUE.equals(sps.gelesen(g.rueckmeldung())));
                }
            }
        });
        Kuppel k = kuppel(cfg(Ruecksetzen.SPS, Schaltart.UMSCHALTEN, Freigaben.standard(), null));

        assertTrue(k.schalten(g, true, TEST).ok());
        assertEquals(true, sps.gelesen(g.rueckmeldung()));
        assertEquals(List.of(g.befehl() + "=true"), sps.geschrieben());

        BefehlErgebnis nochmal = k.schalten(g, true, TEST);
        assertTrue(nochmal.ok());
        assertTrue(nochmal.grund().contains("bereits an"), nochmal.grund());
        assertEquals(1, sps.geschrieben().size(), "kein zweiter Impuls");
    }

    private void gesundeAnlageOhneSpiegel() {
        for (Geraet g : Geraet.values()) sps.wert(g.befehl(), false).wert(g.rueckmeldung(), false);
        sps.wert(Db.NOT_HALT, true).wert(Db.SUMMENALARM, false).wert(Db.SICHERHEITSLUKE, true)
                .wert(Db.REMOTE_AKTIV, true).wert(Db.BEREIT, true).zustand(SpsZustand.VERBUNDEN);
    }

    // ---- Meldungen ---------------------------------------------------------------------------------

    @Test
    void beobachterBekommtJedenBefehlAuchAbgelehnte() {
        Kuppel k = kuppel();
        List<BefehlErgebnis> gemeldet = new ArrayList<>();
        k.befehleBeobachten(e -> {
            throw new IllegalStateException("kaputter Beobachter darf nichts stören");
        });
        k.befehleBeobachten(gemeldet::add);
        k.slewToAzimuth(400, new Auftraggeber("web", "10.0.0.5"));
        k.slewToAzimuth(10, TEST);
        assertEquals(2, gemeldet.size());
        assertEquals(Status.ABGELEHNT, gemeldet.get(0).status());
        assertEquals("10.0.0.5", gemeldet.get(0).auftraggeber().client());
        assertEquals(Status.AUSGEFUEHRT, gemeldet.get(1).status());
    }
}
