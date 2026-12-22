package at.innovametall.orbyx.sim;

import at.innovametall.orbyx.config.ConfigLoader;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Webseite des Simulators über HTTP: Seite, Zustand, Datenstrom, Ereignisse, ungültige Anfragen. */
class SimWebTest {

    private static SpsSimulator simulator;
    private static SimWeb web;
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final ObjectMapper JSON = new ObjectMapper();

    @BeforeAll
    static void starten() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        SimConfig sim = SimConfig.laden(Path.of("sim", "sim.yaml")).mit(port, 1.0);
        simulator = new SpsSimulator(sim, new ConfigLoader(name -> null).load(Path.of(sim.gatewayConfig())).plc());
        simulator.start();
        web = new SimWeb(simulator, new SimConfig.Web("127.0.0.1", 0));
        web.start();
    }

    @AfterAll
    static void beenden() {
        if (web != null) web.close();
        if (simulator != null) simulator.close();
    }

    private static HttpResponse<String> get(String pfad) throws Exception {
        return CLIENT.send(HttpRequest.newBuilder(uri(pfad)).timeout(Duration.ofSeconds(5)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static int post(String pfad) throws Exception {
        return CLIENT.send(HttpRequest.newBuilder(uri(pfad)).timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static URI uri(String pfad) {
        return URI.create("http://127.0.0.1:" + web.port() + pfad);
    }

    private static JsonNode zustand() throws Exception {
        return JSON.readTree(get("/zustand").body());
    }

    @Test
    void seiteUndDateienWerdenAusgeliefert() throws Exception {
        HttpResponse<String> seite = get("/");
        assertEquals(200, seite.statusCode());
        assertTrue(seite.body().contains("Kuppel-Simulator"));
        assertEquals(200, get("/sim.js").statusCode());
        assertEquals(200, get("/sim.css").statusCode());
        assertEquals(404, get("/gibtsnicht.html").statusCode());
        assertEquals(404, get("/%2e%2e/sim.yaml").statusCode());
    }

    @Test
    void zustandEnthaeltWerteModellUndStoerungen() throws Exception {
        JsonNode z = zustand();
        assertTrue(z.get("werte").has("OUT_Status.bLivebit"));
        assertTrue(z.get("werte").get("OUT_Status.wAlarmword").isInt(), "UShort als Zahl");
        assertEquals(90.0, z.get("modell").get("shutterOffen").asDouble());
        assertTrue(z.get("stoerungen").isArray());
        assertTrue(z.get("protokoll").isArray());
    }

    @Test
    void stoerungUndEreignisseWirken() throws Exception {
        assertEquals(204, post("/stoerung?name=WETTERSTATION_NICHT_OK&aktiv=true"));
        assertTrue(zustand().get("stoerungen").toString().contains("WETTERSTATION_NICHT_OK"));
        assertTrue(simulator.aktiveStoerungen().contains(Stoerung.WETTERSTATION_NICHT_OK));
        assertEquals(204, post("/stoerung?name=WETTERSTATION_NICHT_OK&aktiv=false"));
        assertFalse(simulator.aktiveStoerungen().contains(Stoerung.WETTERSTATION_NICHT_OK));

        assertEquals(204, post("/ereignis?name=local"));
        Thread.sleep(400);
        assertTrue(zustand().get("modell").get("local").asBoolean());
        assertEquals(204, post("/ereignis?name=remote"));
        Thread.sleep(400);
        assertFalse(zustand().get("modell").get("local").asBoolean());

        assertEquals(204, post("/umgebung?temperaturOben=-3,5"));
        Thread.sleep(400);
        assertTrue(Math.abs(zustand().get("werte").get("OUT_IO.iTemperaturOben").asInt() + 35) <= 1);
        assertEquals(204, post("/umgebung?temperaturOben=12.5"));
    }

    @Test
    void ungueltigeAnfragenSind400() throws Exception {
        assertEquals(400, post("/stoerung?name=GIBTSNICHT&aktiv=true"));
        assertEquals(400, post("/ereignis?name=sprengen"));
        assertEquals(400, post("/tippen?achse=hoehe&richtung=1"));
        assertEquals(400, post("/tippen?achse=drehen&richtung=x"));
        assertEquals(400, post("/umgebung?feuchteOben=nass"));
        assertEquals(400, post("/gibtsnicht"));
    }

    @Test
    void datenstromLiefertEreignisse() throws Exception {
        HttpResponse<InputStream> r = CLIENT.send(HttpRequest.newBuilder(uri("/strom")).timeout(Duration.ofSeconds(5)).build(),
                HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, r.statusCode());
        assertTrue(r.headers().firstValue("Content-Type").orElse("").startsWith("text/event-stream"));
        try (InputStream in = r.body()) {
            byte[] anfang = in.readNBytes(200);
            assertTrue(new String(anfang, StandardCharsets.UTF_8).startsWith("data: {"));
        }
    }
}
