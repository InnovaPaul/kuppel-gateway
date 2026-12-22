package at.innovametall.orbyx.api;

import at.innovametall.orbyx.config.ConfigException;
import at.innovametall.orbyx.config.ConfigLoader;
import at.innovametall.orbyx.config.DomeConfig;
import at.innovametall.orbyx.dome.Kuppel;
import at.innovametall.orbyx.http.HttpServer;
import at.innovametall.orbyx.plc.FakeSps;
import at.innovametall.orbyx.plc.SpsZustand;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UShort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatusApiTest {

    private static final Map<String, Map<String, String>> NODES = nodes();

    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private FakeSps sps;
    private HttpServer server;

    private static Map<String, Map<String, String>> nodes() {
        Map<String, Map<String, String>> n = new LinkedHashMap<>();
        n.put("OUT_Status", new LinkedHashMap<>(Map.of("bLivebit", "x")));
        n.get("OUT_Status").put("wAlarmword", "x");
        n.put("OUT_IstwerteDrehen", Map.of("diPositionDrehen", "x"));
        return n;
    }

    private static DomeConfig dome() {
        try {
            return new ConfigLoader(n -> null).load(Path.of("config", "gateway.yaml")).dome();
        } catch (ConfigException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void starten() {
        sps = new FakeSps();
        StatusApi api = new StatusApi(new Kuppel(sps, dome(), true, NODES), true, "opc.tcp://sps:4840", "test");
        server = new HttpServer("127.0.0.1", 0, List.of(api));
        server.start();
    }

    @AfterEach
    void beenden() {
        server.close();
    }

    private HttpResponse<String> get(String pfad) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + pfad))
                .timeout(Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void weboberflaecheWirdAusgeliefert() throws Exception {
        HttpResponse<String> seite = get("/");
        assertEquals(200, seite.statusCode());
        assertTrue(seite.body().contains("Kuppel-Gateway"));
        for (String datei : List.of("/app.js", "/style.css")) {
            HttpResponse<String> r = get(datei);
            assertEquals(200, r.statusCode(), datei);
            assertFalse(r.body().isBlank(), datei);
        }
        assertEquals(404, get("/gibtsnicht.html").statusCode());
    }

    @Test
    void statusOhneVerbindungIstUngueltigUndWerteUnbekannt() throws Exception {
        HttpResponse<String> r = get("/orbyx/v1/status");
        assertEquals(200, r.statusCode());
        assertTrue(r.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
        JsonNode s = json.readTree(r.body());
        assertEquals("GETRENNT", s.at("/sps/zustand").asText());
        assertFalse(s.at("/sps/gueltig").asBoolean());
        assertTrue(s.at("/werte/OUT_Status/bLivebit").isNull());
        assertTrue(s.at("/gateway/nurLesen").asBoolean());
        assertEquals("opc.tcp://sps:4840", s.at("/gateway/spsAdresse").asText());
    }

    @Test
    void statusZeigtWerteInConfigReihenfolge() throws Exception {
        sps.wert("OUT_Status.bLivebit", true)
                .wert("OUT_Status.wAlarmword", UShort.valueOf(5))
                .wert("OUT_IstwerteDrehen.diPositionDrehen", 18000)
                .zustand(SpsZustand.VERBUNDEN);
        JsonNode s = json.readTree(get("/orbyx/v1/status").body());
        assertEquals("VERBUNDEN", s.at("/sps/zustand").asText());
        assertTrue(s.at("/sps/gueltig").asBoolean());
        assertTrue(s.at("/werte/OUT_Status/bLivebit").asBoolean());
        assertEquals(5, s.at("/werte/OUT_Status/wAlarmword").asInt());
        assertEquals(18000, s.at("/werte/OUT_IstwerteDrehen/diPositionDrehen").asInt());
        List<String> strukturen = new ArrayList<>();
        s.get("werte").fieldNames().forEachRemaining(strukturen::add);
        assertEquals(List.of("OUT_Status", "OUT_IstwerteDrehen"), strukturen);
    }

    @Test
    void statusEnthaeltKeineZugangsdaten() throws Exception {
        String body = get("/orbyx/v1/status").body().toLowerCase();
        assertFalse(body.contains("password"));
        assertFalse(body.contains("passwort"));
        assertFalse(body.contains("username"));
    }

    @Test
    void streamSendetStatusSofortUndBeiAenderung() throws Exception {
        BlockingQueue<String> ereignisse = new LinkedBlockingQueue<>();
        HttpRequest req = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + server.port() + "/orbyx/v1/status/stream"))
                .header("Accept", "text/event-stream").build(); // wie der Browser (EventSource)
        var antwort = client.sendAsync(req, HttpResponse.BodyHandlers.fromLineSubscriber(
                new java.util.concurrent.Flow.Subscriber<String>() {
                    private String ereignis = "";

                    @Override
                    public void onSubscribe(java.util.concurrent.Flow.Subscription s) {
                        s.request(Long.MAX_VALUE);
                    }

                    @Override
                    public void onNext(String zeile) {
                        if (zeile.startsWith("event:")) ereignis = zeile.substring(6).trim();
                        if (zeile.startsWith("data:")) ereignisse.add(ereignis + " " + zeile.substring(5).trim());
                    }

                    @Override
                    public void onError(Throwable t) {
                    }

                    @Override
                    public void onComplete() {
                    }
                }));
        try {
            String erstes = ereignisse.poll(5, TimeUnit.SECONDS);
            assertNotNull(erstes, "kein erstes Statusereignis");
            assertTrue(erstes.startsWith("status "), erstes);
            assertEquals("GETRENNT", json.readTree(erstes.substring(7)).at("/sps/zustand").asText());

            sps.wert("OUT_IstwerteDrehen.diPositionDrehen", 9000).zustand(SpsZustand.VERBUNDEN);
            JsonNode neu = naechsterStatus(ereignisse);
            assertEquals("VERBUNDEN", neu.at("/sps/zustand").asText());
            assertEquals(9000, neu.at("/werte/OUT_IstwerteDrehen/diPositionDrehen").asInt());
        } finally {
            antwort.cancel(true);
        }
    }

    private JsonNode naechsterStatus(BlockingQueue<String> ereignisse) throws Exception {
        long bis = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < bis) {
            String e = ereignisse.poll(200, TimeUnit.MILLISECONDS);
            if (e != null && e.startsWith("status ")) {
                return json.readTree(e.substring(7));
            }
        }
        throw new AssertionError("kein Statusereignis nach der Änderung");
    }
}
