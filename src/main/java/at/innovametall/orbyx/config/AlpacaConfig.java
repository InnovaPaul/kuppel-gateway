package at.innovametall.orbyx.config;

/**
 * Alpaca-Server (REST) und Discovery (UDP).
 *
 * @param httpPort      Port der Alpaca-REST-API
 * @param discoveryPort UDP-Port der Alpaca-Discovery (Standard 32227)
 * @param serverName    Name in der Management-API
 * @param manufacturer  Hersteller in der Management-API
 * @param location      Standort in der Management-API
 */
public record AlpacaConfig(
        Integer httpPort,
        Integer discoveryPort,
        String serverName,
        String manufacturer,
        String location) {
}
