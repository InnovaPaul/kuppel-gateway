package at.innovametall.orbyx.dome;

import at.innovametall.orbyx.config.ConfigLoader;
import at.innovametall.orbyx.config.GatewayConfig;
import at.innovametall.orbyx.config.PlcConfig;
import at.innovametall.orbyx.dome.BefehlErgebnis.Status;
import at.innovametall.orbyx.plc.MiloSps;
import at.innovametall.orbyx.plc.Sps;
import at.innovametall.orbyx.plc.SpsZustand;
import at.innovametall.orbyx.sim.SimConfig;
import at.innovametall.orbyx.sim.SpsSimulator;
import at.innovametall.orbyx.sim.Stoerung;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Kuppel-Logik Ende zu Ende: {@link Kuppel} -> {@link MiloSps} -> OPC UA -> {@link SpsSimulator}
 * (Zeitfaktor 10, Einstellungen aus {@code config/gateway.yaml} und {@code sim/sim.yaml}). Nie gegen die echte SPS.
 */
class KuppelSimulatorTest {

    private static final Auftraggeber TEST = Auftraggeber.von("test");

    private SpsSimulator simulator;
    private Sps sps;
    private Kuppel kuppel;

    @BeforeEach
    void starten() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        GatewayConfig cfg = new ConfigLoader(n -> null).load(Path.of("config", "gateway.yaml"));
        PlcConfig basis = cfg.plc();
        PlcConfig plc = new PlcConfig("opc.tcp://localhost:" + port, false, basis.securityPolicy(), "", "",
                2000, 1000, 50, 300, false, basis.nodes());
        simulator = new SpsSimulator(SimConfig.laden(Path.of("sim", "sim.yaml")).mit(port, 10.0), plc);
        simulator.start();
        sps = new MiloSps(plc);
        kuppel = new Kuppel(sps, cfg.dome(), false, plc.nodes());
        sps.start();
        warten("SPS verbunden", s -> sps.zustand() == SpsZustand.VERBUNDEN, 10_000);
    }

    @AfterEach
    void beenden() {
        if (sps != null) sps.close();
        if (simulator != null) simulator.close();
    }

    private KuppelStatus warten(String was, Predicate<KuppelStatus> bedingung, long ms) throws InterruptedException {
        long ende = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < ende) {
            KuppelStatus s = kuppel.status();
            if (bedingung.test(s)) return s;
            Thread.sleep(25);
        }
        fail("Zeitüberschreitung: " + was + " – " + kuppel.status());
        return null;
    }

    private static void ok(BefehlErgebnis e) {
        assertEquals(Status.AUSGEFUEHRT, e.status(), e.toString());
    }

    @Test
    void drehenAuf90UndZurueckInDieHomePosition() throws Exception {
        assertTrue(kuppel.status().atHome(), "Simulator startet referenziert auf 0°");
        ok(kuppel.slewToAzimuth(90.0, TEST));
        assertTrue(kuppel.status().slewing(), "Alpaca: Slewing sofort nach dem Befehl");
        warten("dreht wirklich", s -> Boolean.TRUE.equals(s.drehenBewegung()), 2000);
        KuppelStatus s = warten("auf 90°", x -> !x.slewing() && Math.abs(x.azimutGrad() - 90.0) < 0.1, 15_000);
        assertFalse(s.atHome());
        assertEquals(90.0, s.sollAzimutGrad());

        ok(kuppel.slewToAzimuth(0.0, TEST));
        warten("zurück auf Home", KuppelStatus::atHome, 15_000);
    }

    @Test
    void shutterOeffnenUndSchliessen() throws Exception {
        assertEquals(ShutterStatus.ZU, kuppel.status().shutterStatus());
        ok(kuppel.openShutter(TEST));
        assertEquals(ShutterStatus.OEFFNET, kuppel.status().shutterStatus(), "Alpaca: Opening sofort");
        warten("öffnet", s -> s.shutterStatus() == ShutterStatus.OEFFNET, 2000);
        warten("offen", s -> s.shutterStatus() == ShutterStatus.OFFEN, 15_000);
        ok(kuppel.closeShutter(TEST));
        assertEquals(ShutterStatus.SCHLIESST, kuppel.status().shutterStatus(), "Alpaca: Closing sofort");
        warten("schließt", s -> s.shutterStatus() == ShutterStatus.SCHLIESST, 2000);
        warten("zu", s -> s.shutterStatus() == ShutterStatus.ZU, 15_000);
    }

    @Test
    void notHaltWaehrendDerFahrt_sperrtBisResetOhneWiederanlauf() throws Exception {
        ok(kuppel.slewToAzimuth(180.0, TEST));
        warten("dreht wirklich", s -> Boolean.TRUE.equals(s.drehenBewegung()), 2000);
        simulator.stoerung(Stoerung.NOT_HALT, true);
        KuppelStatus s = warten("steht nach Not-Halt", x -> !x.slewing() && Boolean.TRUE.equals(x.notHaltAusgeloest()), 3000);
        double steht = s.azimutGrad();
        assertTrue(steht > 0 && steht < 180, "mitten in der Fahrt gestoppt: " + steht);

        BefehlErgebnis e = kuppel.slewToAzimuth(90.0, TEST);
        assertEquals(Status.ABGELEHNT, e.status());
        assertTrue(e.grund().contains("Not-Halt"), e.grund());

        simulator.stoerung(Stoerung.NOT_HALT, false);
        warten("Not-Halt frei", x -> Boolean.FALSE.equals(x.notHaltAusgeloest()), 3000);
        e = kuppel.slewToAzimuth(90.0, TEST);
        assertTrue(e.grund().contains("Summenalarm"), "Alarm bleibt bis Reset: " + e.grund());

        ok(kuppel.reset(TEST));
        warten("Alarm quittiert", x -> Boolean.FALSE.equals(x.summenalarm()), 3000);
        Thread.sleep(500);
        assertEquals(steht, kuppel.status().azimutGrad(), 0.01, "kein Wiederanlauf nach Reset");
        ok(kuppel.slewToAzimuth(90.0, TEST));
    }

    @Test
    void localBetriebSperrtBewegungAberNichtDasLicht() throws Exception {
        ok(kuppel.localAnwaehlen(TEST));
        warten("Local aktiv", s -> Boolean.TRUE.equals(s.local()), 3000);
        BefehlErgebnis e = kuppel.slewToAzimuth(45.0, TEST);
        assertEquals(Status.ABGELEHNT, e.status());
        assertTrue(e.grund().contains("Remote"), e.grund());

        ok(kuppel.schalten(Geraet.LICHT_KUPPEL_ROT, true, TEST));
        assertEquals(true, kuppel.status().geraete().get(Geraet.LICHT_KUPPEL_ROT));
        ok(kuppel.schalten(Geraet.LICHT_KUPPEL_ROT, false, TEST));

        assertEquals(Status.ABGELEHNT, kuppel.remoteAnwaehlen(TEST).status(), "per Config gesperrt");
    }

    @Test
    void abortSlewHaeltDieKuppelAn() throws Exception {
        ok(kuppel.slewToAzimuth(270.0, TEST)); // kürzester Weg: über 360 rückwärts
        warten("dreht wirklich", s -> Boolean.TRUE.equals(s.drehenBewegung()), 2000);
        ok(kuppel.abortSlew(TEST));
        KuppelStatus s = warten("steht", x -> !x.slewing(), 2000);
        double steht = s.azimutGrad();
        Thread.sleep(500);
        assertEquals(steht, kuppel.status().azimutGrad(), 0.01, "bleibt stehen");
        assertTrue(Math.abs(steht - 270.0) > 1, "Ziel nicht erreicht: " + steht);
    }
}
