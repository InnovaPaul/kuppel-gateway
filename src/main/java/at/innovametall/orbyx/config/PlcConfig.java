package at.innovametall.orbyx.config;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Verbindung zur Kuppel-SPS über OPC UA.
 *
 * @param endpointUrl      OPC-UA-Endpunkt, z. B. {@code opc.tcp://host:4840}
 * @param readOnly         {@code true}: jedes Schreiben an die SPS wird verweigert. Fehlt der Wert, gilt {@code true}.
 * @param securityPolicy   OPC-UA-Security-Policy (vorerst nur {@code None})
 * @param username         Benutzer für OPC UA, leer = anonym
 * @param password         Passwort, nur über Umgebungsvariable gesetzt
 * @param requestTimeoutMs Zeitlimit für Lese-/Schreibanfragen
 * @param livebitTimeoutMs maximale Zeit ohne Wechsel von {@code OUT_Status.bLivebit}
 * @param samplingIntervalMs Abtast-/Sendeintervall des OPC-UA-Abonnements
 * @param reconnectDelayMs  Pause zwischen Verbindungsversuchen, solange keine Verbindung besteht
 * @param gatewayLivebit    {@code true}: das Gateway toggelt jede Sekunde {@code IN_Steuerung.bLivebit}
 *                          (nicht im Nur-Lese-Modus). Fehlt der Wert, gilt {@code false}.
 * @param nodes            NodeIds je Struktur im DB: Struktur -> (Variablenname -> NodeId)
 */
public record PlcConfig(
        String endpointUrl,
        Boolean readOnly,
        String securityPolicy,
        String username,
        String password,
        Integer requestTimeoutMs,
        Integer livebitTimeoutMs,
        Integer samplingIntervalMs,
        Integer reconnectDelayMs,
        Boolean gatewayLivebit,
        Map<String, Map<String, String>> nodes) {

    public PlcConfig {
        // Sicherheit vor Bequemlichkeit: ohne ausdrückliche Angabe wird nicht geschrieben.
        readOnly = readOnly == null || readOnly;
        gatewayLivebit = gatewayLivebit != null && gatewayLivebit;
        username = username == null ? "" : username;
        password = password == null ? "" : password;
        nodes = nodes == null ? Map.of() : copyOrdered(nodes);
    }

    private static Map<String, Map<String, String>> copyOrdered(Map<String, Map<String, String>> source) {
        Map<String, Map<String, String>> copy = new LinkedHashMap<>();
        source.forEach((struct, vars) -> copy.put(struct,
                Collections.unmodifiableMap(new LinkedHashMap<>(vars == null ? Map.of() : vars))));
        return Collections.unmodifiableMap(copy);
    }

    /** Anzahl aller konfigurierten NodeIds. */
    public int nodeCount() {
        return nodes.values().stream().mapToInt(Map::size).sum();
    }

    @Override
    public String toString() {
        return "PlcConfig[endpointUrl=" + endpointUrl + ", readOnly=" + readOnly
                + ", securityPolicy=" + securityPolicy + ", username=" + username
                + ", password=" + (password.isEmpty() ? "" : "***")
                + ", requestTimeoutMs=" + requestTimeoutMs + ", livebitTimeoutMs=" + livebitTimeoutMs
                + ", samplingIntervalMs=" + samplingIntervalMs + ", reconnectDelayMs=" + reconnectDelayMs
                + ", gatewayLivebit=" + gatewayLivebit
                + ", nodes=" + nodeCount() + "]";
    }
}
