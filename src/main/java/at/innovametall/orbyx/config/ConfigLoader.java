package at.innovametall.orbyx.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lädt {@code gateway.yaml}, ersetzt Umgebungsvariablen und prüft alle Werte.
 *
 * <p>Platzhalter in Texten: {@code ${NAME}} (Variable muss gesetzt sein) oder {@code ${NAME:-Standard}}.
 * Unbekannte Schlüssel in der YAML-Datei sind ein Fehler, damit Tippfehler nicht still ignoriert werden.
 * Alle gefundenen Fehler werden gesammelt in einer {@link ConfigException} gemeldet.
 */
public final class ConfigLoader {

    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)(?::-([^}]*))?}");

    private final ObjectMapper mapper = YAMLMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS) // "sps" und "SPS" sind gleich
            .build();

    private final UnaryOperator<String> environment;

    /** Loader, der die echten Umgebungsvariablen des Prozesses verwendet. */
    public ConfigLoader() {
        this(System::getenv);
    }

    /** Loader mit eigener Quelle für Umgebungsvariablen (für Tests). */
    public ConfigLoader(UnaryOperator<String> environment) {
        this.environment = Objects.requireNonNull(environment);
    }

    public GatewayConfig load(Path file) throws ConfigException {
        if (!Files.isRegularFile(file)) {
            throw new ConfigException("Konfigurationsdatei nicht gefunden: " + file.toAbsolutePath());
        }
        try {
            return parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new ConfigException("Konfigurationsdatei nicht lesbar: " + file.toAbsolutePath(), e);
        }
    }

    public GatewayConfig parse(String yaml) throws ConfigException {
        GatewayConfig config;
        try {
            JsonNode tree = mapper.readTree(yaml);
            if (tree == null || !tree.isObject()) {
                throw new ConfigException("Konfiguration ist leer oder kein YAML-Objekt");
            }
            List<String> errors = new ArrayList<>();
            JsonNode resolved = resolvePlaceholders(tree, errors);
            if (!errors.isEmpty()) {
                throw new ConfigException(format(errors));
            }
            config = mapper.treeToValue(resolved, GatewayConfig.class);
        } catch (JsonProcessingException e) {
            throw new ConfigException("Konfiguration fehlerhaft" + pfad(e) + ": " + e.getOriginalMessage(), e);
        }
        validate(config);
        return config;
    }

    /** Pfad des fehlerhaften Schlüssels, z. B. " bei dome.befehle.startbitRuecksetzen" (leer, wenn unbekannt). */
    private static String pfad(JsonProcessingException e) {
        if (!(e instanceof JsonMappingException m) || m.getPath().isEmpty()) return "";
        StringBuilder p = new StringBuilder();
        for (JsonMappingException.Reference r : m.getPath()) {
            if (r.getFieldName() != null) {
                if (!p.isEmpty()) p.append('.');
                p.append(r.getFieldName());
            } else if (r.getIndex() >= 0) {
                p.append('[').append(r.getIndex()).append(']');
            }
        }
        return p.isEmpty() ? "" : " bei " + p;
    }

    // ---- Umgebungsvariablen --------------------------------------------------------------------------

    private JsonNode resolvePlaceholders(JsonNode node, List<String> errors) {
        if (node.isTextual()) {
            return TextNode.valueOf(substitute(node.textValue(), errors));
        }
        if (node.isObject()) {
            ObjectNode copy = mapper.createObjectNode();
            node.properties().forEach(e -> copy.set(e.getKey(), resolvePlaceholders(e.getValue(), errors)));
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = mapper.createArrayNode();
            node.forEach(child -> copy.add(resolvePlaceholders(child, errors)));
            return copy;
        }
        return node;
    }

    private String substitute(String text, List<String> errors) {
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            String value = environment.apply(name);
            if (value == null) {
                value = m.group(2);
            }
            if (value == null) {
                errors.add("Umgebungsvariable " + name + " ist nicht gesetzt");
                value = "";
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        m.appendTail(out);
        return out.toString();
    }

    // ---- Prüfung --------------------------------------------------------------------------------------

    private static void validate(GatewayConfig config) throws ConfigException {
        List<String> errors = new ArrayList<>();

        PlcConfig plc = config.plc();
        if (plc == null) {
            errors.add("Abschnitt 'plc' fehlt");
        } else {
            requireText(errors, "plc.endpointUrl", plc.endpointUrl());
            if (plc.endpointUrl() != null && !plc.endpointUrl().startsWith("opc.tcp://")) {
                errors.add("plc.endpointUrl muss mit opc.tcp:// beginnen: " + plc.endpointUrl());
            }
            requireText(errors, "plc.securityPolicy", plc.securityPolicy());
            requirePositive(errors, "plc.requestTimeoutMs", plc.requestTimeoutMs());
            requirePositive(errors, "plc.livebitTimeoutMs", plc.livebitTimeoutMs());
            requirePositive(errors, "plc.samplingIntervalMs", plc.samplingIntervalMs());
            requirePositive(errors, "plc.reconnectDelayMs", plc.reconnectDelayMs());
            if (plc.nodes().isEmpty()) {
                errors.add("plc.nodes ist leer");
            }
            for (Map.Entry<String, Map<String, String>> struct : plc.nodes().entrySet()) {
                if (struct.getValue().isEmpty()) {
                    errors.add("plc.nodes." + struct.getKey() + " ist leer");
                }
                struct.getValue().forEach((variable, nodeId) ->
                        requireText(errors, "plc.nodes." + struct.getKey() + "." + variable, nodeId));
            }
        }

        validateDome(errors, config.dome());

        AlpacaConfig alpaca = config.alpaca();
        if (alpaca == null) {
            errors.add("Abschnitt 'alpaca' fehlt");
        } else {
            requireText(errors, "alpaca.bindAddress", alpaca.bindAddress());
            requirePort(errors, "alpaca.httpPort", alpaca.httpPort());
            requireText(errors, "alpaca.serverName", alpaca.serverName());
        }

        MqttConfig mqtt = config.mqtt();
        if (mqtt == null) {
            errors.add("Abschnitt 'mqtt' fehlt");
        } else if (mqtt.enabled()) {
            requireText(errors, "mqtt.brokerUrl", mqtt.brokerUrl());
            requireText(errors, "mqtt.clientId", mqtt.clientId());
            requireText(errors, "mqtt.topicPrefix", mqtt.topicPrefix());
            if (mqtt.qos() == null || mqtt.qos() < 0 || mqtt.qos() > 2) {
                errors.add("mqtt.qos muss 0, 1 oder 2 sein: " + mqtt.qos());
            }
            requirePositive(errors, "mqtt.queueCapacity", mqtt.queueCapacity());
        }

        if (!errors.isEmpty()) {
            throw new ConfigException(format(errors));
        }
    }

    private static void validateDome(List<String> errors, DomeConfig dome) {
        if (dome == null) {
            errors.add("Abschnitt 'dome' fehlt");
            return;
        }
        if (dome.befehle() == null) {
            errors.add("Abschnitt 'dome.befehle' fehlt");
        } else {
            requirePositive(errors, "dome.befehle.quittungTimeoutMs", dome.befehle().quittungTimeoutMs());
            requirePositive(errors, "dome.befehle.impulsMs", dome.befehle().impulsMs());
            requirePositive(errors, "dome.befehle.bewegungsstartMs", dome.befehle().bewegungsstartMs());
        }
        if (dome.drehen() == null) {
            errors.add("Abschnitt 'dome.drehen' fehlt");
        } else {
            requireRange(errors, "dome.drehen.homeAzimutGrad", dome.drehen().homeAzimutGrad(), 0, 360, false);
            requireRange(errors, "dome.drehen.toleranzGrad", dome.drehen().toleranzGrad(), 0, 10, true);
            requireRange(errors, "dome.drehen.geschwindigkeitGradProS", dome.drehen().geschwindigkeitGradProS(), 0, 300, true);
        }
        DomeConfig.Shutter s = dome.shutter();
        if (s == null) {
            errors.add("Abschnitt 'dome.shutter' fehlt");
        } else {
            requireRange(errors, "dome.shutter.zuGrad", s.zuGrad(), -360, 360, true);
            requireRange(errors, "dome.shutter.offenGrad", s.offenGrad(), -360, 360, true);
            requireRange(errors, "dome.shutter.toleranzGrad", s.toleranzGrad(), 0, 45, true);
            if (s.zuGrad() != null && s.offenGrad() != null && s.toleranzGrad() != null
                    && Math.abs(s.offenGrad() - s.zuGrad()) <= 2 * s.toleranzGrad()) {
                errors.add("dome.shutter: offenGrad und zuGrad liegen zu nah beieinander (Toleranz "
                        + s.toleranzGrad() + ")");
            }
        }
    }

    /** Wert muss vorhanden sein und in [min, max] liegen (max ausgeschlossen, wenn {@code maxInklusive} false). */
    private static void requireRange(List<String> errors, String key, Double value, double min, double max,
                                     boolean maxInklusive) {
        if (value == null) {
            errors.add(key + " fehlt");
        } else if (value.isNaN() || value < min || (maxInklusive ? value > max : value >= max)) {
            errors.add(key + " muss zwischen " + min + " und " + max + (maxInklusive ? "" : " (ausschließlich)")
                    + " liegen: " + value);
        }
    }

    private static void requireText(List<String> errors, String key, String value) {
        if (value == null || value.isBlank()) {
            errors.add(key + " fehlt oder ist leer");
        }
    }

    private static void requirePositive(List<String> errors, String key, Integer value) {
        if (value == null) {
            errors.add(key + " fehlt");
        } else if (value <= 0) {
            errors.add(key + " muss größer als 0 sein: " + value);
        }
    }

    private static void requirePort(List<String> errors, String key, Integer value) {
        if (value == null) {
            errors.add(key + " fehlt");
        } else if (value < 1 || value > 65535) {
            errors.add(key + " muss zwischen 1 und 65535 liegen: " + value);
        }
    }

    private static String format(List<String> errors) {
        return "Ungültige Konfiguration:\n  - " + String.join("\n  - ", errors);
    }
}
