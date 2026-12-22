package at.innovametall.orbyx.config;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigLoaderTest {

    private static final String VALID = """
            plc:
              endpointUrl: "opc.tcp://localhost:4840"
              readOnly: false
              securityPolicy: "None"
              password: "${PLC_PW}"
              requestTimeoutMs: 5000
              livebitTimeoutMs: 3000
              samplingIntervalMs: 100
              reconnectDelayMs: 2000
              nodes:
                OUT_Status:
                  bLivebit: 'ns=3;s="DB_Ascom"."OUT_Status"."bLivebit"'
                  bNotHalt: 'ns=3;s="DB_Ascom"."OUT_Status"."bNotHalt"'
            dome:
              befehle:
                startbitRuecksetzen: sps
                quittungTimeoutMs: 2000
                impulsMs: 500
                bewegungsstartMs: 3000
              freigaben:
                geraeteNurRemote: false
              drehen:
                homeAzimutGrad: 0.0
                toleranzGrad: 0.5
                geschwindigkeitGradProS: 3.0
              shutter:
                zuGrad: 0.0
                offenGrad: 90.0
                toleranzGrad: 1.0
                zwischenstellung: fehler
              geraete:
                schaltart: zustand
            alpaca:
              bindAddress: "192.168.10.5"
              httpPort: 11111
              serverName: "Test"
            mqtt:
              enabled: true
              brokerUrl: "tcp://localhost:1883"
              clientId: "test"
              topicPrefix: "test/kuppel"
              qos: 1
              password: "${MQTT_PW:-standard}"
              queueCapacity: 10
            """;

    private static final Map<String, String> ENV = Map.of("PLC_PW", "geheim");

    private static ConfigLoader loader(Map<String, String> env) {
        return new ConfigLoader(env::get);
    }

    @Test
    void laedtGueltigeKonfiguration() throws ConfigException {
        GatewayConfig config = loader(ENV).parse(VALID);

        assertEquals("opc.tcp://localhost:4840", config.plc().endpointUrl());
        assertFalse(config.plc().readOnly());
        assertEquals("ns=3;s=\"DB_Ascom\".\"OUT_Status\".\"bLivebit\"",
                config.plc().nodes().get("OUT_Status").get("bLivebit"));
        assertEquals(2, config.plc().nodeCount());
        assertEquals(11111, config.alpaca().httpPort());
        assertEquals("192.168.10.5", config.alpaca().bindAddress());
        assertTrue(config.mqtt().enabled());
        assertEquals(1, config.mqtt().qos());
    }

    @Test
    void ersetztUmgebungsvariablenUndStandardwerte() throws ConfigException {
        GatewayConfig config = loader(ENV).parse(VALID);
        assertEquals("geheim", config.plc().password());
        assertEquals("standard", config.mqtt().password());

        config = loader(Map.of("PLC_PW", "x", "MQTT_PW", "aus-env")).parse(VALID);
        assertEquals("aus-env", config.mqtt().password());
    }

    @Test
    void fehlendeUmgebungsvariableIstFehler() {
        ConfigException e = assertThrows(ConfigException.class, () -> loader(Map.of()).parse(VALID));
        assertTrue(e.getMessage().contains("PLC_PW"), e.getMessage());
    }

    @Test
    void passwortErscheintNichtImToString() throws ConfigException {
        GatewayConfig config = loader(ENV).parse(VALID);
        assertFalse(config.plc().toString().contains("geheim"));
        assertFalse(config.mqtt().toString().contains("standard"));
    }

    @Test
    void nurLeseModusIstStandardWennNichtAngegeben() throws ConfigException {
        String yaml = VALID.replace("  readOnly: false\n", "");
        assertTrue(loader(ENV).parse(yaml).plc().readOnly());
    }

    @Test
    void ungueltigerPortWirdAbgelehnt() {
        String yaml = VALID.replace("httpPort: 11111", "httpPort: 70000");
        ConfigException e = assertThrows(ConfigException.class, () -> loader(ENV).parse(yaml));
        assertTrue(e.getMessage().contains("alpaca.httpPort"), e.getMessage());
    }

    @Test
    void fehlendePflichtfelderWerdenAlleGemeldet() {
        String yaml = VALID
                .replace("  endpointUrl: \"opc.tcp://localhost:4840\"\n", "")
                .replace("  requestTimeoutMs: 5000\n", "");
        ConfigException e = assertThrows(ConfigException.class, () -> loader(ENV).parse(yaml));
        assertTrue(e.getMessage().contains("plc.endpointUrl"), e.getMessage());
        assertTrue(e.getMessage().contains("plc.requestTimeoutMs"), e.getMessage());
    }

    @Test
    void leereNodeIdWirdAbgelehnt() {
        String yaml = VALID.replace("'ns=3;s=\"DB_Ascom\".\"OUT_Status\".\"bNotHalt\"'", "''");
        ConfigException e = assertThrows(ConfigException.class, () -> loader(ENV).parse(yaml));
        assertTrue(e.getMessage().contains("plc.nodes.OUT_Status.bNotHalt"), e.getMessage());
    }

    @Test
    void fehlendeBindAdresseWirdAbgelehnt() {
        String yaml = VALID.replace("  bindAddress: \"192.168.10.5\"\n", "");
        ConfigException e = assertThrows(ConfigException.class, () -> loader(ENV).parse(yaml));
        assertTrue(e.getMessage().contains("alpaca.bindAddress"), e.getMessage());
    }

    @Test
    void unbekannterSchluesselIstFehler() {
        String yaml = VALID.replace("readOnly: false", "readOnyl: false");
        assertThrows(ConfigException.class, () -> loader(ENV).parse(yaml));
    }

    @Test
    void mitgelieferteGatewayYamlIstGueltigUndSicher() throws ConfigException {
        // Gradle führt Tests im Projektverzeichnis aus.
        GatewayConfig config = loader(Map.of()).load(Path.of("config", "gateway.yaml"));
        assertTrue(config.plc().readOnly(), "Ausgelieferte Konfiguration muss im Nur-Lese-Modus sein");
        assertFalse(config.mqtt().enabled());
        assertTrue(config.plc().nodes().get("OUT_Status").containsKey("bLivebit"));
        assertFalse(config.plc().nodes().get("IN_Steuerung").containsKey("bLocalBetriebAktiv"),
                "Variablen mit vermutlichem Kopierfehler dürfen nicht konfiguriert sein");
    }

    @Test
    void domeWerteUndEnumsOhneGrossKleinschreibung() throws Exception {
        DomeConfig d = loader(ENV).parse(VALID).dome();
        assertEquals(DomeConfig.Ruecksetzen.SPS, d.befehle().startbitRuecksetzen());
        assertEquals(DomeConfig.Schaltart.ZUSTAND, d.geraete().schaltart());
        assertEquals(DomeConfig.Zwischenstellung.FEHLER, d.shutter().zwischenstellung());
        assertEquals(90.0, d.shutter().offenGrad());
        assertFalse(d.freigaben().geraeteNurRemote(), "ausdrücklich gesetzt");
    }

    @Test
    void fehlendeFreigabenSindSicher() throws Exception {
        DomeConfig.Freigaben f = loader(ENV).parse(VALID).dome().freigaben();
        assertTrue(f.bewegungNurRemote());
        assertTrue(f.bewegungNurWennBereit());
        assertTrue(f.shutterOeffnenNurBeiWetterOk());
        assertFalse(f.drehenBeiOffenerLuke());
        assertFalse(f.shutterBeiOffenerLuke());
        assertFalse(f.remoteAnwaehlenErlaubt());
        String ohneFreigaben = VALID.replace("  freigaben:\n    geraeteNurRemote: false\n", "");
        assertTrue(loader(ENV).parse(ohneFreigaben).dome().freigaben().geraeteNurRemote());
    }

    @Test
    void unsinnigeDomeWerteSindFehler() {
        String yaml = VALID
                .replace("quittungTimeoutMs: 2000", "quittungTimeoutMs: 0")
                .replace("homeAzimutGrad: 0.0", "homeAzimutGrad: 360.0")
                .replace("offenGrad: 90.0", "offenGrad: 1.5")
                .replace("startbitRuecksetzen: sps", "startbitRuecksetzen: niemand");
        ConfigException e = assertThrows(ConfigException.class, () -> loader(ENV).parse(yaml));
        assertTrue(e.getMessage().contains("startbitRuecksetzen") && e.getMessage().contains("niemand"), e.getMessage());
        String ohneEnum = yaml.replace("startbitRuecksetzen: niemand", "startbitRuecksetzen: SPS");
        e = assertThrows(ConfigException.class, () -> loader(ENV).parse(ohneEnum));
        assertTrue(e.getMessage().contains("quittungTimeoutMs"), e.getMessage());
        assertTrue(e.getMessage().contains("homeAzimutGrad"), e.getMessage());
        assertTrue(e.getMessage().contains("zu nah"), e.getMessage());
    }
}
