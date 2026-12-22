package at.innovametall.orbyx;

import at.innovametall.orbyx.alpaca.AlpacaServer;
import at.innovametall.orbyx.api.StatusApi;
import at.innovametall.orbyx.config.ConfigException;
import at.innovametall.orbyx.config.ConfigLoader;
import at.innovametall.orbyx.config.GatewayConfig;
import at.innovametall.orbyx.dome.Kuppel;
import at.innovametall.orbyx.http.HttpServer;
import at.innovametall.orbyx.plc.MiloSps;
import at.innovametall.orbyx.plc.Sps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * Einstiegspunkt des Gateways.
 *
 * <p>Stand: lädt die Konfiguration, hält die Verbindung zur SPS und bietet auf {@code alpaca.bindAddress:alpaca.httpPort}
 * die Statusseite (Weboberfläche) und ASCOM Alpaca (Dome/0, Switch/0) an. Beenden mit Strg+C bzw. {@code systemctl stop}.
 *
 * <p>Aufruf: {@code java -jar kuppel-gateway-all.jar [pfad/zu/gateway.yaml]}
 * (Standard: {@code config/gateway.yaml} im Arbeitsverzeichnis).
 */
public final class GatewayMain {

    private static final Logger LOG = LoggerFactory.getLogger(GatewayMain.class);
    private static final Path DEFAULT_CONFIG = Path.of("config", "gateway.yaml");

    private GatewayMain() {
    }

    /** Version aus dem JAR-Manifest; beim Start aus der IDE "dev". */
    static String version() {
        String v = GatewayMain.class.getPackage().getImplementationVersion();
        return v == null ? "dev" : v;
    }

    public static void main(String[] args) throws InterruptedException {
        Path configFile = args.length > 0 ? Path.of(args[0]) : DEFAULT_CONFIG;
        LOG.info("Orbyx Kuppel-Gateway {} startet, Konfiguration: {}", version(), configFile.toAbsolutePath());

        GatewayConfig config;
        try {
            config = new ConfigLoader().load(configFile);
        } catch (ConfigException e) {
            LOG.error("{}", e.getMessage());
            System.exit(1);
            return;
        }

        LOG.info("SPS: {}", config.plc());
        LOG.info("Kuppel: {}", config.dome());
        LOG.info("Alpaca: {}", config.alpaca());
        LOG.info("MQTT: {}", config.mqtt());
        if (config.plc().readOnly()) {
            LOG.warn("Nur-Lese-Modus aktiv: Schreiben an die SPS wird verweigert");
        }

        Sps sps = new MiloSps(config.plc());
        Kuppel kuppel = new Kuppel(sps, config.dome(), config.plc().readOnly(), config.plc().nodes());
        StatusApi statusApi = new StatusApi(kuppel, config.plc().readOnly(), config.plc().endpointUrl(), version());
        AlpacaServer alpaca = new AlpacaServer(kuppel, config.alpaca(), version());
        HttpServer http = new HttpServer(config.alpaca().bindAddress(), config.alpaca().httpPort(),
                List.of(statusApi, alpaca));

        CountDownLatch ende = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            LOG.info("Gateway wird beendet");
            http.close();
            sps.close();
            ende.countDown();
        }, "gateway-ende"));

        try {
            http.start();
        } catch (RuntimeException e) {
            LOG.error("HTTP-Server konnte nicht starten ({}:{}): {}", config.alpaca().bindAddress(),
                    config.alpaca().httpPort(), e.getMessage());
            System.exit(1);
            return;
        }
        sps.start();
        ende.await();
    }
}
