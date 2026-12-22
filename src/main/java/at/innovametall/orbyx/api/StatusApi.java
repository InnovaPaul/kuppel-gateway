package at.innovametall.orbyx.api;

import at.innovametall.orbyx.dome.Kuppel;
import at.innovametall.orbyx.dome.KuppelDiagnose;
import at.innovametall.orbyx.dome.KuppelStatus;
import at.innovametall.orbyx.http.HttpModul;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import io.javalin.http.sse.SseClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Nur lesende Status-API für die Weboberfläche.
 * <ul>
 *   <li>{@code GET /orbyx/v1/status} – Momentaufnahme als JSON</li>
 *   <li>{@code GET /orbyx/v1/status/stream} – Server-Sent Events: Ereignis {@code status} bei Änderungen
 *       (gebündelt, höchstens alle {@value #BUENDEL_MS} ms) und {@code ping} alle {@value #PING_S} s</li>
 * </ul>
 * Enthält keine Zugangsdaten.
 */
public final class StatusApi implements HttpModul {

    static final long BUENDEL_MS = 250;
    static final long PING_S = 5;

    private static final Logger LOG = LoggerFactory.getLogger(StatusApi.class);

    private final Kuppel kuppel;
    private final Map<String, Object> gatewayInfo;
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final List<SseClient> clients = new CopyOnWriteArrayList<>();
    private final AtomicBoolean geaendert = new AtomicBoolean();
    private final ScheduledExecutorService ablauf;

    /**
     * @param kuppel     Datenquelle
     * @param nurLesen   Nur-Lese-Modus (wird angezeigt)
     * @param spsAdresse Endpunkt der SPS (wird angezeigt)
     * @param version    Version des Gateways
     */
    public StatusApi(Kuppel kuppel, boolean nurLesen, String spsAdresse, String version) {
        this.kuppel = kuppel;
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("version", version);
        info.put("nurLesen", nurLesen);
        info.put("spsAdresse", spsAdresse);
        this.gatewayInfo = Map.copyOf(info);
        kuppel.beiAenderung(() -> geaendert.set(true));
        ablauf = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "status-stream");
            t.setDaemon(true);
            return t;
        });
        ablauf.scheduleAtFixedRate(this::aenderungenSenden, BUENDEL_MS, BUENDEL_MS, TimeUnit.MILLISECONDS);
        ablauf.scheduleAtFixedRate(this::pingSenden, PING_S, PING_S, TimeUnit.SECONDS);
    }

    @Override
    public void routenAnmelden(RoutesConfig routen) {
        routen.get("/orbyx/v1/status", this::status);
        routen.sse("/orbyx/v1/status/stream", client -> {
            client.keepAlive();
            client.onClose(() -> clients.remove(client));
            clients.add(client);
            senden(client, "status", statusJson());
        });
    }

    private void status(Context ctx) {
        ctx.contentType("application/json; charset=utf-8").result(statusJson());
    }

    String statusJson() {
        KuppelDiagnose d = kuppel.diagnose();
        Map<String, Object> sps = new LinkedHashMap<>();
        sps.put("zustand", d.spsZustand());
        sps.put("gueltig", d.gueltig());
        sps.put("zeit", d.zeit().toString());
        Map<String, Object> antwort = new LinkedHashMap<>();
        antwort.put("gateway", gatewayInfo);
        antwort.put("sps", sps);
        antwort.put("kuppel", kuppelJson(kuppel.status()));
        antwort.put("werte", d.werte());
        try {
            return json.writeValueAsString(antwort);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Status nicht als JSON darstellbar", e);
        }
    }

    /** Kuppel-Status in echten Einheiten (unbekannt = null). */
    private static Map<String, Object> kuppelJson(KuppelStatus s) {
        Map<String, Object> k = new LinkedHashMap<>();
        k.put("azimutGrad", s.azimutGrad());
        k.put("sollAzimutGrad", s.sollAzimutGrad());
        k.put("slewing", s.slewing());
        k.put("atHome", s.atHome());
        k.put("referenziert", s.referenziert());
        k.put("shutterGrad", s.shutterGrad());
        k.put("shutterStatus", s.shutterStatus().name());
        k.put("shutterStatusAlpaca", s.shutterStatus().alpacaWert());
        Map<String, Object> geraete = new LinkedHashMap<>();
        s.geraete().forEach((g, an) -> geraete.put(g.name(), an));
        k.put("geraete", geraete);
        return k;
    }

    private void aenderungenSenden() {
        if (clients.isEmpty() || !geaendert.getAndSet(false)) return;
        try {
            String daten = statusJson();
            clients.forEach(c -> senden(c, "status", daten));
        } catch (RuntimeException e) {
            LOG.error("Status konnte nicht gesendet werden", e);
        }
    }

    private void pingSenden() {
        clients.forEach(c -> senden(c, "ping", "{}"));
    }

    private void senden(SseClient client, String ereignis, String daten) {
        try {
            if (client.terminated()) {
                clients.remove(client);
                return;
            }
            client.sendEvent(ereignis, daten);
        } catch (RuntimeException e) {
            clients.remove(client);
        }
    }

    @Override
    public void beenden() {
        ablauf.shutdownNow();
        clients.forEach(c -> {
            try {
                c.close();
            } catch (RuntimeException ignoriert) {
                // Verbindung ist ohnehin weg
            }
        });
        clients.clear();
    }
}
