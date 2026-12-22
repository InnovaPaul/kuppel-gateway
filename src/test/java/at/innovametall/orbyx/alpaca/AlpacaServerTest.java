package at.innovametall.orbyx.alpaca;

import at.innovametall.orbyx.config.GatewayConfig;
import at.innovametall.orbyx.dome.Kuppel;
import at.innovametall.orbyx.dome.TestAnlage;
import at.innovametall.orbyx.http.HttpServer;
import at.innovametall.orbyx.plc.FakeSps;
import at.innovametall.orbyx.plc.SpsZustand;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Alpaca über HTTP gegen eine Fake-Anlage: Protokoll, Fehlernummern, Dome/0, Switch/0, Management. */
class AlpacaServerTest {

    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private FakeSps sps;
    private HttpServer server;

    private void starten(boolean nurLesen) {
        sps = TestAnlage.gesund();
        GatewayConfig cfg = TestAnlage.config();
        Kuppel kuppel = new Kuppel(sps, cfg.dome(), nurLesen, cfg.plc().nodes());
        server = new HttpServer("127.0.0.1", 0, List.of(new AlpacaServer(kuppel, cfg.alpaca(), "1.2.3")));
        server.start();
    }

    @AfterEach
    void beenden() {
        if (server != null) server.close();
    }

    private HttpResponse<String> roh(String methode, String pfad, String formular) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + pfad))
                .timeout(Duration.ofSeconds(5));
        if (methode.equals("PUT")) {
            b.header("Content-Type", "application/x-www-form-urlencoded")
                    .PUT(HttpRequest.BodyPublishers.ofString(formular));
        }
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode get(String pfad) throws Exception {
        HttpResponse<String> r = roh("GET", pfad, "");
        assertEquals(200, r.statusCode(), pfad + ": " + r.body());
        return json.readTree(r.body());
    }

    private JsonNode put(String pfad, String formular) throws Exception {
        HttpResponse<String> r = roh("PUT", pfad, formular);
        assertEquals(200, r.statusCode(), pfad + ": " + r.body());
        return json.readTree(r.body());
    }

    private static void ok(JsonNode a) {
        assertEquals(0, a.get("ErrorNumber").asInt(), a.toString());
        assertEquals("", a.get("ErrorMessage").asText());
    }

    private static void fehler(JsonNode a, int nummer) {
        assertEquals(nummer, a.get("ErrorNumber").asInt(), a.toString());
        assertFalse(a.get("ErrorMessage").asText().isBlank());
    }

    private void verbinden(String geraet) throws Exception {
        ok(put("/api/v1/" + geraet + "/0/connect", ""));
    }

    // ---- Protokoll und Management -------------------------------------------------------------------

    @Test
    void managementApi() throws Exception {
        starten(false);
        assertEquals(1, get("/management/apiversions").get("Value").get(0).asInt());
        JsonNode d = get("/management/v1/description").get("Value");
        assertEquals("1.2.3", d.get("ManufacturerVersion").asText());
        assertFalse(d.get("ServerName").asText().isBlank());
        JsonNode g = get("/management/v1/configureddevices").get("Value");
        assertEquals(2, g.size());
        assertEquals("Dome", g.get(0).get("DeviceType").asText());
        assertEquals("Switch", g.get(1).get("DeviceType").asText());
        assertEquals(36, g.get(0).get("UniqueID").asText().length());
        assertFalse(g.get(0).get("UniqueID").asText().equals(g.get(1).get("UniqueID").asText()));
    }

    @Test
    void transaktionsIdsUndParameterOhneGrossKleinschreibung() throws Exception {
        starten(false);
        JsonNode a = get("/api/v1/dome/0/name?clienttransactionid=77&CLIENTID=5");
        assertEquals(77, a.get("ClientTransactionID").asLong());
        long s1 = a.get("ServerTransactionID").asLong();
        JsonNode b = get("/api/v1/dome/0/name");
        assertEquals(0, b.get("ClientTransactionID").asLong(), "ohne ID: 0");
        assertTrue(b.get("ServerTransactionID").asLong() > s1, "fortlaufend");
        assertEquals(0, get("/api/v1/dome/0/name?ClientTransactionID=abc").get("ClientTransactionID").asLong());

        ok(put("/api/v1/dome/0/connected", "CONNECTED=True&ClientTransactionID=9"));
        assertTrue(get("/api/v1/dome/0/connected").get("Value").asBoolean());
    }

    @Test
    void unverstaendlicheAnfragenSind400() throws Exception {
        starten(false);
        assertEquals(400, roh("GET", "/api/v1/dome/1/name", "").statusCode(), "Gerät 1 gibt es nicht");
        assertEquals(400, roh("GET", "/api/v1/telescope/0/name", "").statusCode());
        assertEquals(400, roh("GET", "/api/v1/dome/x/name", "").statusCode());
        assertEquals(400, roh("GET", "/api/v1/dome/0/Name", "").statusCode(), "Pfad nicht klein geschrieben");
        assertEquals(400, roh("GET", "/api/v1/dome/0/gibtsnicht", "").statusCode());
        assertEquals(400, roh("PUT", "/api/v1/dome/0/azimuth", "").statusCode(), "Azimuth ist nur GET");
        verbinden("dome");
        assertEquals(400, roh("PUT", "/api/v1/dome/0/slewtoazimuth", "").statusCode(), "Parameter fehlt");
        assertEquals(400, roh("PUT", "/api/v1/dome/0/slewtoazimuth", "Azimuth=abc").statusCode());
        assertTrue(sps.geschrieben().isEmpty());
    }

    @Test
    void gemeinsameEigenschaften() throws Exception {
        starten(false);
        for (String g : List.of("dome", "switch")) {
            assertEquals(3, get("/api/v1/" + g + "/0/interfaceversion").get("Value").asInt());
            assertEquals("1.2", get("/api/v1/" + g + "/0/driverversion").get("Value").asText());
            assertEquals(0, get("/api/v1/" + g + "/0/supportedactions").get("Value").size());
            assertFalse(get("/api/v1/" + g + "/0/connecting").get("Value").asBoolean());
            fehler(put("/api/v1/" + g + "/0/action", "Action=Demo&Parameters="), AlpacaFehler.ACTION_NOT_IMPLEMENTED);
            fehler(put("/api/v1/" + g + "/0/commandblind", "Command=x&Raw=false"), AlpacaFehler.NOT_IMPLEMENTED);
        }
    }

    // ---- Connected -------------------------------------------------------------------------------------

    @Test
    void ohneConnectNotConnectedUndNichtsGeschrieben() throws Exception {
        starten(false);
        assertFalse(get("/api/v1/dome/0/connected").get("Value").asBoolean());
        fehler(get("/api/v1/dome/0/azimuth"), AlpacaFehler.NOT_CONNECTED);
        fehler(put("/api/v1/dome/0/slewtoazimuth", "Azimuth=10"), AlpacaFehler.NOT_CONNECTED);
        fehler(get("/api/v1/dome/0/devicestate"), AlpacaFehler.NOT_CONNECTED);
        assertTrue(get("/api/v1/dome/0/cansetazimuth").get("Value").asBoolean(), "Fähigkeiten ohne Verbindung");
        assertTrue(sps.geschrieben().isEmpty());

        verbinden("dome");
        assertTrue(get("/api/v1/dome/0/connected").get("Value").asBoolean());
        sps.zustand(SpsZustand.LIVEBIT_AUSGEFALLEN);
        assertFalse(get("/api/v1/dome/0/connected").get("Value").asBoolean(), "SPS weg = nicht verbunden");
        fehler(get("/api/v1/dome/0/azimuth"), AlpacaFehler.NOT_CONNECTED);
        fehler(put("/api/v1/dome/0/connected", "Connected=true"), AlpacaFehler.SPS_FEHLER);
        sps.zustand(SpsZustand.VERBUNDEN);
        assertTrue(get("/api/v1/dome/0/connected").get("Value").asBoolean(), "kommt die SPS zurück, wieder verbunden");
        ok(put("/api/v1/dome/0/disconnect", ""));
        assertFalse(get("/api/v1/dome/0/connected").get("Value").asBoolean());
    }

    // ---- Dome ------------------------------------------------------------------------------------------

    @Test
    void domeStatusUndFaehigkeiten() throws Exception {
        starten(false);
        verbinden("dome");
        assertEquals(0.0, get("/api/v1/dome/0/azimuth").get("Value").asDouble());
        assertTrue(get("/api/v1/dome/0/athome").get("Value").asBoolean());
        assertEquals(1, get("/api/v1/dome/0/shutterstatus").get("Value").asInt(), "zu");
        assertFalse(get("/api/v1/dome/0/slewing").get("Value").asBoolean());
        assertFalse(get("/api/v1/dome/0/slaved").get("Value").asBoolean());
        for (String f : List.of("canpark", "cansetaltitude", "cansetpark", "canslave", "cansyncazimuth")) {
            assertFalse(get("/api/v1/dome/0/" + f).get("Value").asBoolean(), f);
        }
        for (String f : List.of("canfindhome", "cansetazimuth", "cansetshutter")) {
            assertTrue(get("/api/v1/dome/0/" + f).get("Value").asBoolean(), f);
        }
        fehler(get("/api/v1/dome/0/altitude"), AlpacaFehler.NOT_IMPLEMENTED);
        fehler(get("/api/v1/dome/0/atpark"), AlpacaFehler.NOT_IMPLEMENTED);
        for (String m : List.of("park", "setpark")) fehler(put("/api/v1/dome/0/" + m, ""), AlpacaFehler.NOT_IMPLEMENTED);
        fehler(put("/api/v1/dome/0/slewtoaltitude", "Altitude=10"), AlpacaFehler.NOT_IMPLEMENTED);
        fehler(put("/api/v1/dome/0/synctoazimuth", "Azimuth=10"), AlpacaFehler.NOT_IMPLEMENTED);
        fehler(put("/api/v1/dome/0/slaved", "Slaved=true"), AlpacaFehler.NOT_IMPLEMENTED);
        ok(put("/api/v1/dome/0/slaved", "Slaved=false"));

        JsonNode zustand = get("/api/v1/dome/0/devicestate").get("Value");
        List<String> namen = new java.util.ArrayList<>();
        zustand.forEach(e -> namen.add(e.get("Name").asText()));
        assertEquals(List.of("AtHome", "Azimuth", "ShutterStatus", "Slewing", "TimeStamp"), namen);
        assertTrue(sps.geschrieben().isEmpty());
    }

    @Test
    void slewToAzimuthUndSofortSlewing() throws Exception {
        starten(false);
        verbinden("dome");
        ok(put("/api/v1/dome/0/slewtoazimuth", "azimuth=180.5"));
        assertTrue(sps.geschrieben().contains("IN_SollwerteDrehen.diPositionDrehen=18050"), sps.geschrieben().toString());
        assertTrue(get("/api/v1/dome/0/slewing").get("Value").asBoolean(), "Slewing sofort nach dem Befehl");
        ok(put("/api/v1/dome/0/abortslew", ""));
        assertFalse(get("/api/v1/dome/0/slewing").get("Value").asBoolean());

        ok(put("/api/v1/dome/0/openshutter", ""));
        assertEquals(2, get("/api/v1/dome/0/shutterstatus").get("Value").asInt(), "Opening sofort");
    }

    @Test
    void fehlernummernAusDerKuppelLogik() throws Exception {
        starten(false);
        verbinden("dome");
        fehler(put("/api/v1/dome/0/slewtoazimuth", "Azimuth=360"), AlpacaFehler.INVALID_VALUE);
        fehler(put("/api/v1/dome/0/slewtoazimuth", "Azimuth=-1"), AlpacaFehler.INVALID_VALUE);
        sps.wert(TestAnlage.variable("NOT_HALT"), false);
        JsonNode a = put("/api/v1/dome/0/slewtoazimuth", "Azimuth=10");
        fehler(a, AlpacaFehler.INVALID_OPERATION);
        assertTrue(a.get("ErrorMessage").asText().contains("Not-Halt"));
        ok(put("/api/v1/dome/0/abortslew", "")); // Stopp geht immer
        sps.wert(TestAnlage.variable("NOT_HALT"), true).quittiert(false);
        fehler(put("/api/v1/dome/0/findhome", ""), AlpacaFehler.SPS_FEHLER);
    }

    @Test
    void nurLeseModusMeldetInvalidOperation() throws Exception {
        starten(true);
        verbinden("dome");
        JsonNode a = put("/api/v1/dome/0/slewtoazimuth", "Azimuth=10");
        fehler(a, AlpacaFehler.INVALID_OPERATION);
        assertTrue(a.get("ErrorMessage").asText().contains("Nur-Lese-Modus"));
        assertEquals(0.0, get("/api/v1/dome/0/azimuth").get("Value").asDouble(), "Lesen geht");
        assertTrue(sps.geschrieben().isEmpty());
    }

    // ---- Switch ----------------------------------------------------------------------------------------

    @Test
    void switchBeschreibungUndGrenzen() throws Exception {
        starten(false);
        assertEquals(11, get("/api/v1/switch/0/maxswitch").get("Value").asInt());
        assertEquals("Licht Kuppel weiß", get("/api/v1/switch/0/getswitchname?Id=0").get("Value").asText());
        assertEquals("Remote-Betrieb", get("/api/v1/switch/0/getswitchname?Id=6").get("Value").asText());
        assertEquals(0.0, get("/api/v1/switch/0/minswitchvalue?Id=0").get("Value").asDouble());
        assertEquals(1.0, get("/api/v1/switch/0/maxswitchvalue?Id=0").get("Value").asDouble());
        assertEquals(1.0, get("/api/v1/switch/0/switchstep?Id=0").get("Value").asDouble());
        assertTrue(get("/api/v1/switch/0/canwrite?Id=5").get("Value").asBoolean(), "Heizung");
        assertFalse(get("/api/v1/switch/0/canwrite?Id=6").get("Value").asBoolean(), "Remote: per Config gesperrt");
        assertFalse(get("/api/v1/switch/0/canwrite?Id=7").get("Value").asBoolean(), "Temperatur");
        assertFalse(get("/api/v1/switch/0/canasync?Id=0").get("Value").asBoolean());
        for (String id : List.of("-1", "11")) {
            fehler(get("/api/v1/switch/0/getswitchname?Id=" + id), AlpacaFehler.INVALID_VALUE);
            fehler(put("/api/v1/switch/0/setswitch", "Id=" + id + "&State=true"), AlpacaFehler.INVALID_VALUE);
        }
        fehler(put("/api/v1/switch/0/setswitchname", "Id=0&Name=x"), AlpacaFehler.NOT_IMPLEMENTED);
        fehler(put("/api/v1/switch/0/setasync", "Id=0&State=true"), AlpacaFehler.NOT_IMPLEMENTED);
    }

    @Test
    void switchSchaltenUndMesswerte() throws Exception {
        starten(false);
        fehler(get("/api/v1/switch/0/getswitch?Id=0"), AlpacaFehler.NOT_CONNECTED);
        verbinden("switch");
        assertFalse(get("/api/v1/switch/0/getswitch?Id=1").get("Value").asBoolean());
        ok(put("/api/v1/switch/0/setswitch", "Id=1&State=true"));
        assertEquals(List.of("IN_Steuerung.bLichtKuppelRotEinAus=true"), sps.geschrieben());
        assertTrue(get("/api/v1/switch/0/getswitch?Id=1").get("Value").asBoolean());
        assertEquals(1.0, get("/api/v1/switch/0/getswitchvalue?Id=1").get("Value").asDouble());
        ok(put("/api/v1/switch/0/setswitchvalue", "Id=1&Value=0"));
        assertFalse(get("/api/v1/switch/0/getswitch?Id=1").get("Value").asBoolean());
        ok(put("/api/v1/switch/0/setswitchvalue", "Id=1&Value=0.75"));
        assertEquals(1.0, get("/api/v1/switch/0/getswitchvalue?Id=1").get("Value").asDouble(), "auf 1 gerundet");
        ok(put("/api/v1/switch/0/setswitchvalue", "Id=1&Value=0.25"));
        assertEquals(0.0, get("/api/v1/switch/0/getswitchvalue?Id=1").get("Value").asDouble(), "auf 0 gerundet");
        fehler(put("/api/v1/switch/0/setswitchvalue", "Id=1&Value=1.5"), AlpacaFehler.INVALID_VALUE);
        fehler(put("/api/v1/switch/0/setswitchvalue", "Id=1&Value=-0.1"), AlpacaFehler.INVALID_VALUE);

        assertEquals(12.5, get("/api/v1/switch/0/getswitchvalue?Id=7").get("Value").asDouble(), 1e-9);
        assertTrue(get("/api/v1/switch/0/getswitch?Id=7").get("Value").asBoolean());
        fehler(get("/api/v1/switch/0/getswitchvalue?Id=8"), AlpacaFehler.INVALID_OPERATION); // unbekannt
        fehler(put("/api/v1/switch/0/setswitch", "Id=7&State=true"), AlpacaFehler.NOT_IMPLEMENTED);
        fehler(put("/api/v1/switch/0/setswitch", "Id=6&State=true"), AlpacaFehler.NOT_IMPLEMENTED);
        assertEquals(1.0, get("/api/v1/switch/0/getswitchvalue?Id=6").get("Value").asDouble(), "Remote aktiv");

        JsonNode zustand = get("/api/v1/switch/0/devicestate").get("Value");
        assertTrue(zustand.toString().contains("GetSwitchValue7"));
        assertFalse(zustand.toString().contains("GetSwitchValue8"), "unbekannte Werte fehlen");
    }
}
