package at.innovametall.orbyx.sim;

import at.innovametall.orbyx.config.ConfigLoader;
import at.innovametall.orbyx.config.PlcConfig;
import org.eclipse.milo.opcua.sdk.client.OpcUaClient;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.enumerated.TimestampsToReturn;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Simulator über echtes OPC UA: Server auf freiem Port, Zugriff mit dem Milo-Client wie später das Gateway.
 * Zeitfaktor 5, damit die Tests schnell laufen.
 */
class SpsSimulatorTest {

    private static PlcConfig plc;
    private static SpsSimulator simulator;
    private static OpcUaClient client;

    @BeforeAll
    static void starten() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        SimConfig sim = SimConfig.laden(Path.of("sim", "sim.yaml")).mit(port, 5.0);
        plc = new ConfigLoader(name -> null).load(Path.of(sim.gatewayConfig())).plc();
        simulator = new SpsSimulator(sim, plc);
        simulator.start();
        client = OpcUaClient.create(simulator.endpointUrl());
        client.connect();
    }

    @AfterAll
    static void beenden() throws Exception {
        if (client != null) client.disconnect();
        if (simulator != null) simulator.close();
    }

    @AfterEach
    void aufraeumen() throws Exception {
        for (Stoerung st : Stoerung.values()) simulator.stoerung(st, false);
        schreiben("IN_Steuerung", "bReset", true);
        warten("OUT_Status", "bSummenalarm", Boolean.FALSE::equals);
    }

    private static NodeId id(String struktur, String variable) {
        return NodeId.parse(plc.nodes().get(struktur).get(variable));
    }

    private static Object lesen(String struktur, String variable) throws Exception {
        return client.readValue(0, TimestampsToReturn.Neither, id(struktur, variable)).getValue().getValue();
    }

    private static StatusCode schreiben(NodeId knoten, Object wert) throws Exception {
        return client.writeValues(List.of(knoten), List.of(DataValue.valueOnly(new Variant(wert)))).get(0);
    }

    private static void schreiben(String struktur, String variable, Object wert) throws Exception {
        StatusCode sc = schreiben(id(struktur, variable), wert);
        assertTrue(sc.isGood(), "Schreiben " + struktur + "." + variable + ": " + sc);
    }

    private static Object warten(String struktur, String variable, Predicate<Object> bedingung) throws Exception {
        long ende = System.currentTimeMillis() + 10_000;
        Object wert = null;
        while (System.currentTimeMillis() < ende) {
            wert = lesen(struktur, variable);
            if (bedingung.test(wert)) return wert;
            Thread.sleep(50);
        }
        fail(struktur + "." + variable + " hat den erwarteten Wert nicht erreicht, zuletzt: " + wert);
        return null;
    }

    @Test
    void variablenHabenDieNodeIdsUndTypenAusDerConfig() throws Exception {
        assertEquals(3, id("OUT_Status", "bLivebit").getNamespaceIndex().intValue());
        assertTrue(lesen("OUT_Status", "bLivebit") instanceof Boolean);
        assertTrue(lesen("OUT_IstwerteDrehen", "diPositionDrehen") instanceof Integer, "DInt -> Int32");
        assertTrue(lesen("OUT_IstwerteDrehen", "iGeschwindigkeitDrehen") instanceof Short, "Int -> Int16");
        assertTrue(lesen("OUT_IO", "iTemperaturOben") instanceof Short);
        assertEquals("UShort", lesen("OUT_Status", "wAlarmword").getClass().getSimpleName(), "Word -> UInt16");
        // Umlaute und Schrägstriche in den Namen
        assertTrue(lesen("OUT_Status", "bDrehantriebGenullt/referenziert") instanceof Boolean);
        assertTrue(lesen("IN_Steuerung", "bLüfterEin") instanceof Boolean);
    }

    @Test
    void livebitWechselt() throws Exception {
        Object start = lesen("OUT_Status", "bLivebit");
        warten("OUT_Status", "bLivebit", w -> !w.equals(start));
    }

    @Test
    void drehenUeberOpcUa() throws Exception {
        long ziel = 4500 + Math.round(Math.random() * 1000);
        schreiben("IN_SollwerteDrehen", "diPositionDrehen", (int) ziel);
        schreiben("IN_SollwerteDrehen", "iGeschwindigkeitDrehen", (short) 3000);
        schreiben("IN_Steuerung", "bStartPositionierungDrehen", true);

        warten("IN_Steuerung", "bStartPositionierungDrehen", Boolean.FALSE::equals);
        warten("OUT_IstwerteDrehen", "diPositionDrehen", w -> ((Integer) w) == ziel);
        assertEquals(Boolean.TRUE, lesen("OUT_Status", "bDrehenInPosition"));
        assertEquals(Boolean.FALSE, lesen("OUT_Status", "bDrehenBewegung"));
    }

    @Test
    void ausgaengeSindFuerClientsNichtSchreibbar() throws Exception {
        StatusCode sc = schreiben(id("OUT_Status", "bNotHalt"), true);
        assertTrue(sc.isBad(), "OUT_* darf nicht beschreibbar sein: " + sc);
    }

    @Test
    void stoerungsschalterUeberOpcUa() throws Exception {
        NodeId schalter = new NodeId(3, "Simulator." + Stoerung.NOT_HALT.knotenName());
        assertTrue(schreiben(schalter, true).isGood());
        warten("OUT_Status", "bNotHalt", Boolean.FALSE::equals);
        assertEquals(Boolean.TRUE, lesen("OUT_Status", "bSummenalarm"));
        assertEquals(Boolean.FALSE, lesen("OUT_Status", "bBereit"));
        assertTrue(schreiben(schalter, false).isGood());
        warten("OUT_Status", "bNotHalt", Boolean.TRUE::equals);
    }

    @Test
    void lichtWirdZurueckgemeldet() throws Exception {
        schreiben("IN_Steuerung", "bLichtKuppelWeißEinAus", true);
        warten("OUT_Status", "bLichtKuppelWeiß", Boolean.TRUE::equals);
        schreiben("IN_Steuerung", "bLichtKuppelWeißEinAus", false);
        warten("OUT_Status", "bLichtKuppelWeiß", Boolean.FALSE::equals);
        assertFalse((Boolean) lesen("OUT_Status", "bLichtKuppelWeiß"));
    }
}
