package at.innovametall.orbyx.sim;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Konfiguration des Simulators ({@code sim/sim.yaml}). */
public record SimConfig(
        String gatewayConfig,
        OpcUa opcua,
        int taktMs,
        double zeitfaktor,
        Handshake handshake,
        Drehen drehen,
        Shutter shutter,
        Umgebung umgebung,
        Web web) {

    public record OpcUa(String bindAddress, int port, String hostname) {
    }

    /** Wer setzt Start-/Stopp-Bits zurück. */
    public enum Ruecksetzen { SPS, GATEWAY }

    /** Wie die SPS auf Start-/Stopp-Bits reagiert. */
    public enum Ausloesung { FLANKE, ZUSTAND }

    public record Handshake(String startbitsRuecksetzen, String ausloesung) {
        public Ruecksetzen ruecksetzen() {
            return Ruecksetzen.valueOf(startbitsRuecksetzen.trim().toUpperCase());
        }

        public Ausloesung ausloesungsArt() {
            return Ausloesung.valueOf(ausloesung.trim().toUpperCase());
        }
    }

    public record Drehen(double geschwindigkeit, double startposition, double homePosition,
                         boolean startReferenziert, double blockierAlarmNachS) {
    }

    /** Betriebsart der Shutter-Befehle {@code bShutter_open/_close}. */
    public enum ShutterBetrieb { START, TIPPEN }

    public record Shutter(String betrieb, double geschwindigkeit, double positionZu, double positionOffen,
                          double startposition) {
        public ShutterBetrieb betriebsArt() {
            return ShutterBetrieb.valueOf(betrieb.trim().toUpperCase());
        }
    }

    public record Umgebung(double temperaturOben, double temperaturUnten, double feuchteOben, double feuchteUnten) {
    }

    /** Webseite des Simulators (Ansicht und Ereignisknöpfe). Fehlt der Abschnitt, ist sie aus. */
    public record Web(String bindAddress, int port) {
    }

    /** Kopie mit anderem Port und Zeitfaktor (für Tests). */
    public SimConfig mit(int port, double neuerZeitfaktor) {
        return new SimConfig(gatewayConfig, new OpcUa(opcua.bindAddress(), port, opcua.hostname()),
                taktMs, neuerZeitfaktor, handshake, drehen, shutter, umgebung, web);
    }

    /** Kopie mit anderem Handshake bzw. Shutter-Betrieb (für Tests). */
    public SimConfig mit(Ruecksetzen ruecksetzen, Ausloesung ausloesung, ShutterBetrieb shutterBetrieb) {
        return new SimConfig(gatewayConfig, opcua, taktMs, zeitfaktor,
                new Handshake(ruecksetzen.name(), ausloesung.name()), drehen,
                new Shutter(shutterBetrieb.name(), shutter.geschwindigkeit(), shutter.positionZu(),
                        shutter.positionOffen(), shutter.startposition()),
                umgebung, web);
    }

    public static SimConfig laden(Path datei) throws IOException {
        ObjectMapper mapper = new ObjectMapper(new YAMLFactory())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
        SimConfig config = mapper.readValue(Files.readString(datei), SimConfig.class);
        config.pruefen();
        return config;
    }

    private void pruefen() {
        List<String> fehler = new ArrayList<>();
        if (gatewayConfig == null || gatewayConfig.isBlank()) fehler.add("gatewayConfig fehlt");
        if (opcua == null) {
            fehler.add("opcua fehlt");
        } else if (opcua.port() < 0 || opcua.port() > 65535) {
            fehler.add("opcua.port ungültig: " + opcua.port());
        }
        if (taktMs <= 0) fehler.add("taktMs muss > 0 sein");
        if (zeitfaktor <= 0) fehler.add("zeitfaktor muss > 0 sein");
        if (handshake == null || drehen == null || shutter == null || umgebung == null) {
            fehler.add("Abschnitte handshake, drehen, shutter und umgebung sind Pflicht");
        } else {
            try {
                handshake.ruecksetzen();
                handshake.ausloesungsArt();
                shutter.betriebsArt();
            } catch (IllegalArgumentException | NullPointerException e) {
                fehler.add("handshake.startbitsRuecksetzen (sps|gateway), handshake.ausloesung (flanke|zustand) "
                        + "oder shutter.betrieb (start|tippen) ungültig");
            }
            if (drehen.geschwindigkeit() <= 0) fehler.add("drehen.geschwindigkeit muss > 0 sein");
            if (shutter.geschwindigkeit() <= 0) fehler.add("shutter.geschwindigkeit muss > 0 sein");
            if (shutter.positionOffen() == shutter.positionZu()) fehler.add("shutter: offen und zu sind gleich");
        }
        if (web != null && (web.port() < 0 || web.port() > 65535)) fehler.add("web.port ungültig: " + web.port());
        if (!fehler.isEmpty()) {
            throw new IllegalArgumentException("Ungültige sim.yaml:\n  - " + String.join("\n  - ", fehler));
        }
    }
}
