package at.innovametall.orbyx.config;

/**
 * Alpaca-Server (REST). Keine Discovery: Adresse und Port werden beim Kunden einmalig fest in der
 * Teleskopsoftware eingetragen.
 *
 * @param bindAddress  IP-Adresse, auf der der Server lauscht ({@code 0.0.0.0} = alle Netzwerkkarten)
 * @param httpPort     Port der Alpaca-REST-API
 * @param serverName   Name in der Management-API
 * @param manufacturer Hersteller in der Management-API
 * @param location     Standort in der Management-API
 */
public record AlpacaConfig(
        String bindAddress,
        Integer httpPort,
        String serverName,
        String manufacturer,
        String location) {
}
