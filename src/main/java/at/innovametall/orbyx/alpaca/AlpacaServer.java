package at.innovametall.orbyx.alpaca;

import at.innovametall.orbyx.config.AlpacaConfig;
import at.innovametall.orbyx.dome.Auftraggeber;
import at.innovametall.orbyx.dome.Kuppel;
import at.innovametall.orbyx.http.HttpModul;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ASCOM Alpaca: Geräte-API {@code /api/v1/{typ}/{nummer}/{methode}} (GET und PUT) und Management-API.
 * Keine Discovery (CLAUDE.md). Läuft auf dem gemeinsamen HTTP-Server.
 *
 * <ul>
 *   <li>Antwort immer JSON mit {@code ClientTransactionID} (Echo), {@code ServerTransactionID} (fortlaufend),
 *       {@code ErrorNumber}, {@code ErrorMessage} und – bei Rückgabewerten – {@code Value}.</li>
 *   <li>Fehler einer Methode: HTTP 200 mit ErrorNumber. Unverständliche Anfrage (Pfad, Gerät, Parameter): HTTP 400
 *       mit Text. Unerwarteter Fehler: HTTP 500 mit Text.</li>
 *   <li>Parameternamen ohne Groß-/Kleinschreibung; Pfade müssen klein geschrieben sein.</li>
 * </ul>
 */
public final class AlpacaServer implements HttpModul {

    private static final Logger LOG = LoggerFactory.getLogger(AlpacaServer.class);

    private final AlpacaConfig cfg;
    private final String version;
    private final List<AlpacaGeraet> geraete;
    private final AtomicLong serverTransaktion = new AtomicLong();
    private final ObjectMapper json = new ObjectMapper();

    public AlpacaServer(Kuppel kuppel, AlpacaConfig cfg, String version) {
        this.cfg = cfg;
        this.version = version;
        String anlage = cfg.serverName() + "|" + cfg.location();
        this.geraete = List.of(
                new DomeGeraet(kuppel, 0, anlage, version),
                new SwitchGeraet(kuppel, 0, anlage, version));
    }

    @Override
    public void routenAnmelden(RoutesConfig routen) {
        routen.get("/api/v1/{typ}/{nummer}/{methode}", ctx -> geraeteAnfrage(ctx, false));
        routen.put("/api/v1/{typ}/{nummer}/{methode}", ctx -> geraeteAnfrage(ctx, true));
        routen.get("/management/apiversions", ctx -> antworten(ctx, parameter(ctx, false), List.of(1), 0, ""));
        routen.get("/management/v1/description", ctx -> antworten(ctx, parameter(ctx, false), beschreibung(), 0, ""));
        routen.get("/management/v1/configureddevices",
                ctx -> antworten(ctx, parameter(ctx, false), konfigurierteGeraete(), 0, ""));
    }

    private void geraeteAnfrage(Context ctx, boolean put) {
        AlpacaParameter p;
        try {
            p = parameter(ctx, put);
        } catch (RuntimeException e) {
            fehlerText(ctx, 400, "Parameter nicht lesbar: " + e.getMessage());
            return;
        }
        String typ = ctx.pathParam("typ");
        String methode = ctx.pathParam("methode");
        if (!typ.equals(typ.toLowerCase(Locale.ROOT)) || !methode.equals(methode.toLowerCase(Locale.ROOT))) {
            fehlerText(ctx, 400, "Pfade müssen klein geschrieben sein: " + ctx.path());
            return;
        }
        AlpacaGeraet geraet = finden(typ, ctx.pathParam("nummer"));
        if (geraet == null) {
            fehlerText(ctx, 400, "Gerät nicht vorhanden: " + typ + "/" + ctx.pathParam("nummer"));
            return;
        }
        long clientId = p.uint32("ClientID");
        Auftraggeber von = new Auftraggeber("alpaca", ctx.ip() + (clientId != 0 ? " ClientID " + clientId : ""));
        try {
            Object wert = put ? geraet.put(methode, p, von) : geraet.get(methode, p);
            antworten(ctx, p, wert, 0, "");
        } catch (AlpacaFehler e) {
            LOG.debug("Alpaca {} {}/{}/{}: Fehler 0x{} {}", put ? "PUT" : "GET", typ, geraet.nummer(), methode,
                    Integer.toHexString(e.nummer()), e.getMessage());
            antworten(ctx, p, AlpacaGeraet.KEIN_WERT, e.nummer(), e.getMessage());
        } catch (AlpacaParameter.UngueltigeAnfrage e) {
            fehlerText(ctx, 400, e.getMessage());
        } catch (RuntimeException e) {
            LOG.error("Alpaca {} {}/{}/{}: unerwarteter Fehler", put ? "PUT" : "GET", typ, geraet.nummer(), methode, e);
            fehlerText(ctx, 500, "Interner Fehler: " + e);
        }
    }

    private AlpacaGeraet finden(String typ, String nummer) {
        int nr;
        try {
            nr = Integer.parseInt(nummer);
        } catch (NumberFormatException e) {
            return null;
        }
        for (AlpacaGeraet g : geraete) {
            if (g.typ().equals(typ) && g.nummer() == nr) return g;
        }
        return null;
    }

    private static AlpacaParameter parameter(Context ctx, boolean put) {
        return new AlpacaParameter(put ? ctx.formParamMap() : ctx.queryParamMap());
    }

    private void antworten(Context ctx, AlpacaParameter p, Object wert, int fehlerNummer, String fehlerText) {
        Map<String, Object> antwort = new LinkedHashMap<>();
        if (wert != AlpacaGeraet.KEIN_WERT) antwort.put("Value", wert);
        antwort.put("ClientTransactionID", p.uint32("ClientTransactionID"));
        antwort.put("ServerTransactionID", serverTransaktion.incrementAndGet());
        antwort.put("ErrorNumber", fehlerNummer);
        antwort.put("ErrorMessage", fehlerText);
        try {
            ctx.status(200).contentType("application/json; charset=utf-8").result(json.writeValueAsString(antwort));
        } catch (JsonProcessingException e) {
            fehlerText(ctx, 500, "Antwort nicht als JSON darstellbar");
        }
    }

    private static void fehlerText(Context ctx, int status, String text) {
        ctx.status(status).contentType("text/plain; charset=utf-8").result(text);
    }

    private Map<String, Object> beschreibung() {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("ServerName", cfg.serverName());
        b.put("Manufacturer", cfg.manufacturer());
        b.put("ManufacturerVersion", version);
        b.put("Location", cfg.location());
        return b;
    }

    private List<Map<String, Object>> konfigurierteGeraete() {
        return geraete.stream().map(g -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("DeviceName", g.name());
            m.put("DeviceType", g.typ().equals("dome") ? "Dome" : "Switch");
            m.put("DeviceNumber", g.nummer());
            m.put("UniqueID", g.eindeutigeId());
            return m;
        }).toList();
    }
}
