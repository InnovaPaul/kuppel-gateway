package at.innovametall.orbyx.http;

import io.javalin.Javalin;
import io.javalin.http.staticfiles.Location;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Gemeinsamer HTTP-Server des Gateways (Javalin) – ein Port für alles:
 * <ul>
 *   <li>{@code /} Weboberfläche (statische Dateien aus {@code src/main/resources/web}, im JAR enthalten)</li>
 *   <li>{@code /orbyx/v1/...} eigene API</li>
 *   <li>später {@code /api/v1/...} und {@code /management/...} für Alpaca</li>
 * </ul>
 */
public final class HttpServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(HttpServer.class);

    private final String bindAddress;
    private final int port;
    private final List<HttpModul> module;
    private Javalin app;

    public HttpServer(String bindAddress, int port, List<HttpModul> module) {
        this.bindAddress = bindAddress;
        this.port = port;
        this.module = List.copyOf(module);
    }

    public void start() {
        app = Javalin.create(config -> {
            config.startup.showJavalinBanner = false;
            config.staticFiles.add(sf -> {
                sf.hostedPath = "/";
                sf.directory = "/web";
                sf.location = Location.CLASSPATH;
            });
            module.forEach(m -> m.routenAnmelden(config.routes));
        });
        app.start(bindAddress, port);
        LOG.info("HTTP-Server läuft auf {}:{} – Weboberfläche: http://{}:{}/", bindAddress, port(),
                "0.0.0.0".equals(bindAddress) ? "localhost" : bindAddress, port());
    }

    /** Tatsächlicher Port (bei Port 0 vom System vergeben). */
    public int port() {
        return app == null ? port : app.port();
    }

    @Override
    public void close() {
        module.forEach(m -> {
            try {
                m.beenden();
            } catch (RuntimeException e) {
                LOG.warn("Modul ließ sich nicht sauber beenden: {}", e.getMessage());
            }
        });
        if (app != null) {
            app.stop();
            app = null;
        }
    }
}
