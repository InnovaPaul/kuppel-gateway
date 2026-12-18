package at.innovametall.orbyx;

import at.innovametall.orbyx.config.ConfigException;
import at.innovametall.orbyx.config.ConfigLoader;
import at.innovametall.orbyx.config.GatewayConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/**
 * Einstiegspunkt des Gateways.
 *
 * <p>Phase 1: lädt und prüft nur die Konfiguration und beendet sich wieder. Es wird keine Verbindung
 * zur SPS aufgebaut und nichts geschrieben.
 *
 * <p>Aufruf: {@code java -jar kuppel-gateway-all.jar [pfad/zu/gateway.yaml]}
 * (Standard: {@code config/gateway.yaml} im Arbeitsverzeichnis).
 */
public final class GatewayMain {

    private static final Logger LOG = LoggerFactory.getLogger(GatewayMain.class);
    private static final Path DEFAULT_CONFIG = Path.of("config", "gateway.yaml");

    private GatewayMain() {
    }

    public static void main(String[] args) {
        Path configFile = args.length > 0 ? Path.of(args[0]) : DEFAULT_CONFIG;
        LOG.info("Orbyx Kuppel-Gateway startet, Konfiguration: {}", configFile.toAbsolutePath());

        GatewayConfig config;
        try {
            config = new ConfigLoader().load(configFile);
        } catch (ConfigException e) {
            LOG.error("{}", e.getMessage());
            System.exit(1);
            return;
        }

        LOG.info("SPS: {}", config.plc());
        LOG.info("Alpaca: {}", config.alpaca());
        LOG.info("MQTT: {}", config.mqtt());
        if (config.plc().readOnly()) {
            LOG.warn("Nur-Lese-Modus aktiv: Schreiben an die SPS wird verweigert");
        }
        LOG.info("Konfiguration geprüft. Weitere Dienste folgen in den nächsten Phasen.");
    }
}
