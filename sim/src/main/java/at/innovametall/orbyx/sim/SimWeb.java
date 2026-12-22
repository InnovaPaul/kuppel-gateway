package at.innovametall.orbyx.sim;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Webseite des Simulators: Kuppel-Ansicht live, Ereignisse und Störungen per Knopf, Bedienpult vor Ort.
 *
 * <p>Nur für die Entwicklung, nie Teil des Gateways. Die Seite schreibt <b>nie</b> in {@code IN_*}: sie wirkt nur
 * auf das, was an einer echten Anlage vor Ort passieren kann (Störungen, Bedienpult, Wetter), damit kein zweiter
 * Weg an der Logik des Gateways vorbei entsteht.
 *
 * <pre>
 * GET  /               Seite (aus /sim-web im Klassenpfad)
 * GET  /zustand        Zustand als JSON
 * GET  /strom          Zustand als Server-Sent Events (alle 100 ms)
 * POST /stoerung?name=NOT_HALT&amp;aktiv=true
 * POST /ereignis?name=local|remote|quittieren|neustart|referenzVerlieren
 * POST /tippen?achse=drehen|shutter&amp;richtung=1|-1      (Totmann: erneut senden, solange gedrückt)
 * POST /umgebung?temperaturOben=..&amp;temperaturUnten=..&amp;feuchteOben=..&amp;feuchteUnten=..
 * </pre>
 */
public final class SimWeb implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SimWeb.class);
    private static final long STROM_TAKT_MS = 100;

    private final SpsSimulator simulator;
    private final HttpServer server;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final ObjectMapper json = new ObjectMapper();
    private volatile boolean beendet;

    public SimWeb(SpsSimulator simulator, SimConfig.Web config) throws IOException {
        this.simulator = simulator;
        server = HttpServer.create(new InetSocketAddress(config.bindAddress(), config.port()), 0);
        server.setExecutor(threads);
        server.createContext("/", this::behandeln);
    }

    public void start() {
        server.start();
        LOG.info("Simulator-Webseite: http://localhost:{}/", port());
    }

    public int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        beendet = true;
        server.stop(0);
        threads.shutdownNow();
    }

    // ---- Anfragen ------------------------------------------------------------------------------------

    private void behandeln(HttpExchange ex) throws IOException {
        try (ex) {
            String pfad = ex.getRequestURI().getPath();
            String methode = ex.getRequestMethod();
            Map<String, String> q = parameter(ex.getRequestURI().getRawQuery());
            if (methode.equals("GET")) {
                switch (pfad) {
                    case "/zustand" -> senden(ex, 200, "application/json", json.writeValueAsBytes(zustand()));
                    case "/strom" -> strom(ex);
                    default -> datei(ex, pfad.equals("/") ? "/index.html" : pfad);
                }
            } else if (methode.equals("POST")) {
                String fehler = switch (pfad) {
                    case "/stoerung" -> stoerung(q);
                    case "/ereignis" -> ereignis(q);
                    case "/tippen" -> tippen(q);
                    case "/umgebung" -> umgebung(q);
                    default -> "unbekannt: " + pfad;
                };
                if (fehler == null) {
                    senden(ex, 204, "text/plain", new byte[0]);
                } else {
                    senden(ex, 400, "text/plain; charset=utf-8", fehler.getBytes(StandardCharsets.UTF_8));
                }
            } else {
                senden(ex, 405, "text/plain", new byte[0]);
            }
        } catch (IOException e) {
            // Browser hat die Verbindung geschlossen – kein Fehler
        } catch (RuntimeException e) {
            LOG.error("Fehler in der Simulator-Webseite", e);
        }
    }

    private String stoerung(Map<String, String> q) {
        Stoerung st;
        try {
            st = Stoerung.valueOf(q.getOrDefault("name", ""));
        } catch (IllegalArgumentException e) {
            return "unbekannte Störung: " + q.get("name");
        }
        simulator.stoerung(st, Boolean.parseBoolean(q.get("aktiv")));
        return null;
    }

    private String ereignis(Map<String, String> q) {
        KuppelModell m = simulator.modell();
        String name = q.getOrDefault("name", "");
        switch (name) {
            case "local" -> m.pultLocal();
            case "remote" -> m.pultRemote();
            case "quittieren" -> m.pultQuittieren();
            case "neustart" -> m.spsNeustart();
            case "referenzVerlieren" -> m.referenzVerlieren();
            default -> {
                return "unbekanntes Ereignis: " + name;
            }
        }
        LOG.info("Ereignis vor Ort: {}", name);
        return null;
    }

    private String tippen(Map<String, String> q) {
        String achse = q.getOrDefault("achse", "");
        if (!achse.equals("drehen") && !achse.equals("shutter")) return "achse muss drehen oder shutter sein";
        int richtung;
        try {
            richtung = Integer.parseInt(q.getOrDefault("richtung", ""));
        } catch (NumberFormatException e) {
            return "richtung muss eine Zahl sein";
        }
        simulator.modell().tippen(achse.equals("shutter"), richtung);
        return null;
    }

    private String umgebung(Map<String, String> q) {
        try {
            simulator.modell().umgebung(zahl(q, "temperaturOben"), zahl(q, "temperaturUnten"),
                    zahl(q, "feuchteOben"), zahl(q, "feuchteUnten"));
            return null;
        } catch (NumberFormatException e) {
            return "keine Zahl: " + e.getMessage();
        }
    }

    private static Double zahl(Map<String, String> q, String name) {
        String s = q.get(name);
        return s == null || s.isBlank() ? null : Double.valueOf(s.replace(',', '.'));
    }

    // ---- Zustand -------------------------------------------------------------------------------------

    Map<String, Object> zustand() {
        Map<String, Object> z = new LinkedHashMap<>();
        z.put("zeit", System.currentTimeMillis());
        z.put("werte", simulator.abbild().alle());
        z.put("modell", simulator.modell().anzeige());
        z.put("stoerungen", simulator.aktiveStoerungen().stream().map(Enum::name).toList());
        List<Map<String, Object>> protokoll = simulator.abbild().protokoll().stream().map(e -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("zeit", e.zeitMs());
            m.put("variable", e.schluessel());
            m.put("wert", e.wert() instanceof org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UShort u
                    ? u.intValue() : e.wert());
            m.put("vonSps", e.vonSps());
            return m;
        }).toList();
        z.put("protokoll", protokoll);
        z.put("opcua", simulator.endpointUrl());
        return z;
    }

    private void strom(HttpExchange ex) throws IOException {
        ex.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
        ex.getResponseHeaders().add("Cache-Control", "no-cache");
        ex.sendResponseHeaders(200, 0);
        OutputStream out = ex.getResponseBody();
        while (!beendet) {
            out.write(("data: " + json.writeValueAsString(zustand()) + "\n\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            try {
                Thread.sleep(STROM_TAKT_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    // ---- Hilfen --------------------------------------------------------------------------------------

    private void datei(HttpExchange ex, String pfad) throws IOException {
        if (pfad.contains("..") || !pfad.matches("/[a-zA-Z0-9._-]+")) {
            senden(ex, 404, "text/plain", new byte[0]);
            return;
        }
        try (InputStream in = SimWeb.class.getResourceAsStream("/sim-web" + pfad)) {
            if (in == null) {
                senden(ex, 404, "text/plain", new byte[0]);
                return;
            }
            String typ = pfad.endsWith(".html") ? "text/html; charset=utf-8"
                    : pfad.endsWith(".js") ? "text/javascript; charset=utf-8"
                    : pfad.endsWith(".css") ? "text/css; charset=utf-8" : "application/octet-stream";
            ex.getResponseHeaders().add("Cache-Control", "no-cache");
            senden(ex, 200, typ, in.readAllBytes());
        }
    }

    private static void senden(HttpExchange ex, int status, String typ, byte[] inhalt) throws IOException {
        ex.getResponseHeaders().add("Content-Type", typ);
        ex.sendResponseHeaders(status, inhalt.length == 0 ? -1 : inhalt.length);
        if (inhalt.length > 0) {
            try (OutputStream out = ex.getResponseBody()) {
                out.write(inhalt);
            }
        }
    }

    private static Map<String, String> parameter(String rawQuery) {
        Map<String, String> m = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) return m;
        for (String teil : rawQuery.split("&")) {
            int i = teil.indexOf('=');
            String k = URLDecoder.decode(i < 0 ? teil : teil.substring(0, i), StandardCharsets.UTF_8);
            String v = i < 0 ? "" : URLDecoder.decode(teil.substring(i + 1), StandardCharsets.UTF_8);
            m.put(k, v);
        }
        return m;
    }
}
