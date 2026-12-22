package at.innovametall.orbyx.plc;

import at.innovametall.orbyx.config.ConfigLoader;
import at.innovametall.orbyx.config.PlcConfig;
import at.innovametall.orbyx.sim.SimConfig;
import at.innovametall.orbyx.sim.SpsSimulator;
import at.innovametall.orbyx.sim.Stoerung;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * SPS-Anbindung gegen den SPS-Simulator (eigener Port je Test, Zeitfaktor 5, Livebit-Grenze 1 s).
 * Nie gegen die echte SPS (Regel 5).
 */
class MiloSpsTest {

    private int port;
    private SimConfig simConfig;
    private PlcConfig basis;
    private SpsSimulator simulator;
    private final List<Sps> offen = new ArrayList<>();

    @BeforeEach
    void aufbauen() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        simConfig = SimConfig.laden(Path.of("sim", "sim.yaml")).mit(port, 5.0);
        basis = new ConfigLoader(name -> null).load(Path.of("config", "gateway.yaml")).plc();
    }

    @AfterEach
    void abbauen() {
        offen.forEach(Sps::close);
        if (simulator != null) simulator.close();
    }

    private void simulatorStarten() throws Exception {
        simulator = new SpsSimulator(simConfig, plcConfig(false));
        simulator.start();
    }

    private PlcConfig plcConfig(boolean readOnly) {
        return new PlcConfig("opc.tcp://localhost:" + port, readOnly, basis.securityPolicy(), "", "",
                2000, 1000, 50, 300, false, basis.nodes());
    }

    private Sps sps(boolean readOnly) {
        Sps sps = new MiloSps(plcConfig(readOnly));
        offen.add(sps);
        sps.start();
        return sps;
    }

    private static void warten(String was, BooleanSupplier bedingung, long ms) throws InterruptedException {
        long ende = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < ende) {
            if (bedingung.getAsBoolean()) return;
            Thread.sleep(25);
        }
        fail("Zeitüberschreitung: " + was);
    }

    @Test
    void verbindetSichUndLiestAlleWerte() throws Exception {
        simulatorStarten();
        Sps sps = sps(false);
        warten("VERBUNDEN", () -> sps.zustand() == SpsZustand.VERBUNDEN, 10_000);

        SpsAbbild abbild = sps.abbild();
        assertTrue(abbild.gueltig());
        assertEquals(basis.nodeCount(), abbild.werte().size(), "alle konfigurierten Variablen gelesen");
        assertEquals(true, abbild.bool("OUT_Status.bNotHalt").orElseThrow());
        assertTrue(abbild.zahl("OUT_IO.iTemperaturOben").isPresent());

        boolean livebit = abbild.bool(MiloSps.LIVEBIT_SPS).orElseThrow();
        warten("Livebit per Abonnement", () -> sps.abbild().bool(MiloSps.LIVEBIT_SPS).orElse(livebit) != livebit, 3000);
    }

    @Test
    void schreibtSollwertUndStartbitNacheinander() throws Exception {
        simulatorStarten();
        Sps sps = sps(false);
        warten("VERBUNDEN", () -> sps.zustand() == SpsZustand.VERBUNDEN, 10_000);

        var befehl = new LinkedHashMap<String, Object>();
        befehl.put("IN_SollwerteDrehen.diPositionDrehen", 4500);
        befehl.put("IN_SollwerteDrehen.iGeschwindigkeitDrehen", 3000);
        befehl.put("IN_Steuerung.bStartPositionierungDrehen", true);
        SchreibErgebnis e = sps.schreibenNacheinander(befehl);
        assertTrue(e.ok(), e.toString());

        warten("Kuppel auf 45°", () -> sps.abbild().zahl("OUT_IstwerteDrehen.diPositionDrehen").orElse(-1L) == 4500, 10_000);
        warten("SPS setzt Startbit zurück", () -> !sps.abbild().bool("IN_Steuerung.bStartPositionierungDrehen").orElse(true), 2000);
        assertEquals(true, sps.abbild().bool("OUT_Status.bDrehenInPosition").orElseThrow());
    }

    @Test
    void nurLeseModusSchreibtNichts() throws Exception {
        simulatorStarten();
        Sps leser = sps(true);
        Sps beobachter = sps(false);
        warten("beide VERBUNDEN", () -> leser.zustand() == SpsZustand.VERBUNDEN
                && beobachter.zustand() == SpsZustand.VERBUNDEN, 10_000);

        SchreibErgebnis e = leser.schreiben("IN_Steuerung.bLüfterEin", true);
        assertEquals(SchreibErgebnis.Status.ABGELEHNT, e.status());
        assertTrue(e.grund().contains("Nur-Lese"), e.grund());
        Thread.sleep(300);
        assertEquals(false, beobachter.abbild().bool("OUT_Status.bLüfterEin/Aus").orElseThrow(), "Simulator unverändert");
    }

    @Test
    void ungueltigeSchreibauftraegeWerdenAbgelehnt() throws Exception {
        simulatorStarten();
        Sps sps = sps(false);
        warten("VERBUNDEN", () -> sps.zustand() == SpsZustand.VERBUNDEN, 10_000);

        assertEquals(SchreibErgebnis.Status.ABGELEHNT, sps.schreiben("OUT_Status.bNotHalt", true).status());
        assertEquals(SchreibErgebnis.Status.ABGELEHNT, sps.schreiben("IN_Steuerung.gibtsNicht", true).status());
        assertEquals(SchreibErgebnis.Status.ABGELEHNT,
                sps.schreiben("IN_SollwerteDrehen.iGeschwindigkeitDrehen", 40000).status(), "Int16-Bereich");
        assertEquals(SchreibErgebnis.Status.ABGELEHNT,
                sps.schreiben("IN_Steuerung.bLüfterEin", 1).status(), "Bool erwartet");
        assertEquals(SchreibErgebnis.Status.ABGELEHNT,
                sps.schreiben("IN_SollwerteDrehen.diPositionDrehen", 12.5).status(), "Ganzzahl erwartet");
    }

    @Test
    void ohneSpsGetrenntUndKeinSchreiben_danachAutomatischVerbunden() throws Exception {
        Sps sps = sps(false);
        Thread.sleep(800);
        assertEquals(SpsZustand.GETRENNT, sps.zustand());
        assertFalse(sps.abbild().gueltig());
        assertTrue(sps.abbild().werte().isEmpty());
        SchreibErgebnis e = sps.schreiben("IN_Steuerung.bLüfterEin", true);
        assertEquals(SchreibErgebnis.Status.ABGELEHNT, e.status());
        assertTrue(e.grund().contains("GETRENNT"), e.grund());

        simulatorStarten();
        warten("VERBUNDEN nach Start der SPS", () -> sps.zustand() == SpsZustand.VERBUNDEN, 10_000);
    }

    @Test
    void eingefrorenesLivebitWirdErkannt() throws Exception {
        simulatorStarten();
        Sps sps = sps(false);
        List<SpsZustand> verlauf = new ArrayList<>();
        sps.beobachten(new SpsBeobachter() {
            @Override
            public void zustandGeaendert(SpsZustand alt, SpsZustand neu) {
                synchronized (verlauf) {
                    verlauf.add(neu);
                }
            }
        });
        warten("VERBUNDEN", () -> sps.zustand() == SpsZustand.VERBUNDEN, 10_000);

        simulator.stoerung(Stoerung.LIVEBIT_EINGEFROREN, true);
        warten("LIVEBIT_AUSGEFALLEN", () -> sps.zustand() == SpsZustand.LIVEBIT_AUSGEFALLEN, 3000);
        assertFalse(sps.abbild().gueltig());
        assertEquals(SchreibErgebnis.Status.ABGELEHNT, sps.schreiben("IN_Steuerung.bLüfterEin", true).status());

        simulator.stoerung(Stoerung.LIVEBIT_EINGEFROREN, false);
        warten("wieder VERBUNDEN", () -> sps.zustand() == SpsZustand.VERBUNDEN, 3000);
        synchronized (verlauf) {
            assertTrue(verlauf.contains(SpsZustand.LIVEBIT_AUSGEFALLEN), verlauf.toString());
        }
    }

    @Test
    void ohneLivebitWechselNieVerbunden() throws Exception {
        // SPS "hängt" schon beim Verbinden: das Gateway darf sie nie als VERBUNDEN ansehen
        simulatorStarten();
        simulator.stoerung(Stoerung.LIVEBIT_EINGEFROREN, true);
        Thread.sleep(300);
        Sps sps = sps(false);
        List<SpsZustand> verlauf = new ArrayList<>();
        sps.beobachten(new SpsBeobachter() {
            @Override
            public void zustandGeaendert(SpsZustand alt, SpsZustand neu) {
                synchronized (verlauf) {
                    verlauf.add(neu);
                }
            }
        });
        warten("LIVEBIT_AUSGEFALLEN", () -> sps.zustand() == SpsZustand.LIVEBIT_AUSGEFALLEN, 10_000);
        assertEquals(basis.nodeCount(), sps.abbild().werte().size(), "Werte für die Diagnose vorhanden");
        assertFalse(sps.abbild().gueltig());
        synchronized (verlauf) {
            assertFalse(verlauf.contains(SpsZustand.VERBUNDEN), verlauf.toString());
        }
    }

    @Test
    void verbindungsverlustUndWiederverbindung() throws Exception {
        simulatorStarten();
        Sps sps = sps(false);
        warten("VERBUNDEN", () -> sps.zustand() == SpsZustand.VERBUNDEN, 10_000);

        simulator.close();
        simulator = null;
        warten("nicht mehr VERBUNDEN", () -> sps.zustand() != SpsZustand.VERBUNDEN, 5000);
        assertFalse(sps.abbild().gueltig());
        warten("GETRENNT, Werte verworfen", () -> sps.zustand() == SpsZustand.GETRENNT
                && sps.abbild().werte().isEmpty(), 30_000);

        simulatorStarten();
        warten("wieder VERBUNDEN", () -> sps.zustand() == SpsZustand.VERBUNDEN, 60_000);
        assertEquals(basis.nodeCount(), sps.abbild().werte().size());
        assertTrue(sps.schreiben("IN_Steuerung.bLüfterEin", true).ok());
        warten("Lüfter-Rückmeldung nach Wiederverbindung",
                () -> sps.abbild().bool("OUT_Status.bLüfterEin/Aus").orElse(false), 3000);
    }
}
