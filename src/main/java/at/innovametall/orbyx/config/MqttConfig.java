package at.innovametall.orbyx.config;

/**
 * MQTT-Protokollierung der Befehle. Abschaltbar; darf die Steuerung nie beeinflussen.
 *
 * @param enabled       MQTT an/aus. Fehlt der Wert, gilt {@code false}.
 * @param brokerUrl     z. B. {@code tcp://host:1883}
 * @param clientId      MQTT-Client-ID
 * @param topicPrefix   Präfix aller Topics
 * @param qos           Quality of Service (0, 1 oder 2)
 * @param username      Benutzer, leer = anonym
 * @param password      Passwort, nur über Umgebungsvariable gesetzt
 * @param queueCapacity Größe der Warteschlange für Meldungen
 */
public record MqttConfig(
        Boolean enabled,
        String brokerUrl,
        String clientId,
        String topicPrefix,
        Integer qos,
        String username,
        String password,
        Integer queueCapacity) {

    public MqttConfig {
        enabled = enabled != null && enabled;
        username = username == null ? "" : username;
        password = password == null ? "" : password;
    }

    @Override
    public String toString() {
        return "MqttConfig[enabled=" + enabled + ", brokerUrl=" + brokerUrl + ", clientId=" + clientId
                + ", topicPrefix=" + topicPrefix + ", qos=" + qos + ", username=" + username
                + ", password=" + (password.isEmpty() ? "" : "***")
                + ", queueCapacity=" + queueCapacity + "]";
    }
}
