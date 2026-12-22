package at.innovametall.orbyx.config;

/**
 * Gesamte Konfiguration des Gateways, wie sie aus {@code config/gateway.yaml} geladen wird.
 * Wird nur über {@link ConfigLoader} erzeugt; dort werden alle Werte geprüft.
 */
public record GatewayConfig(PlcConfig plc, DomeConfig dome, AlpacaConfig alpaca, MqttConfig mqtt) {
}
