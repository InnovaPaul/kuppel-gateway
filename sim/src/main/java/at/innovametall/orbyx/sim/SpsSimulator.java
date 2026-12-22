package at.innovametall.orbyx.sim;

import at.innovametall.orbyx.config.PlcConfig;
import org.eclipse.milo.opcua.sdk.server.EndpointConfig;
import org.eclipse.milo.opcua.sdk.server.OpcUaServer;
import org.eclipse.milo.opcua.sdk.server.OpcUaServerConfig;
import org.eclipse.milo.opcua.stack.core.NamespaceTable;
import org.eclipse.milo.opcua.stack.core.security.SecurityPolicy;
import org.eclipse.milo.opcua.stack.core.transport.TransportProfile;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.enumerated.MessageSecurityMode;
import org.eclipse.milo.opcua.stack.core.types.structured.BuildInfo;
import org.eclipse.milo.opcua.stack.transport.server.tcp.OpcTcpServerTransport;
import org.eclipse.milo.opcua.stack.transport.server.tcp.OpcTcpServerTransportConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.eclipse.milo.opcua.sdk.server.OpcUaServerConfig.USER_TOKEN_POLICY_ANONYMOUS;

/**
 * Der SPS-Simulator: OPC-UA-Server (ohne Security, anonym) plus Simulationstakt.
 *
 * <p>Nur für Entwicklung und Tests. Verwendet dieselben NodeIds wie das Gateway ({@link PlcConfig#nodes()}).
 */
public final class SpsSimulator implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SpsSimulator.class);

    private final SimConfig config;
    private final OpcUaServer server;
    private final SpsNamespace namespace;
    private final Prozessabbild abbild = new Prozessabbild();
    private final KuppelModell modell;
    private final ScheduledExecutorService takt;

    public SpsSimulator(SimConfig config, PlcConfig plc) {
        this.config = config;
        this.modell = new KuppelModell(config);
        Map<String, Map<String, String>> nodeIds = plc.nodes();
        int namespaceIndex = einheitlicherNamespaceIndex(nodeIds);

        EndpointConfig endpoint = EndpointConfig.newBuilder()
                .setTransportProfile(TransportProfile.TCP_UASC_UABINARY)
                .setBindAddress(config.opcua().bindAddress())
                .setBindPort(config.opcua().port())
                .setHostname(config.opcua().hostname())
                .setPath("")
                .setSecurityPolicy(SecurityPolicy.None)
                .setSecurityMode(MessageSecurityMode.None)
                .addTokenPolicies(USER_TOKEN_POLICY_ANONYMOUS)
                .build();

        OpcUaServerConfig serverConfig = OpcUaServerConfig.builder()
                .setApplicationUri("urn:innovametall:orbyx:kuppel-sim")
                .setProductUri("urn:innovametall:orbyx:kuppel-sim")
                .setApplicationName(LocalizedText.english("Orbyx Kuppel-SPS-Simulator"))
                .setEndpoints(Set.of(endpoint))
                .setBuildInfo(new BuildInfo("urn:innovametall:orbyx:kuppel-sim", "Innovametall",
                        "Orbyx Kuppel-SPS-Simulator", OpcUaServer.SDK_VERSION, "", DateTime.now()))
                .build();

        server = new OpcUaServer(serverConfig,
                profile -> new OpcTcpServerTransport(OpcTcpServerTransportConfig.newBuilder().build()));

        // Die NodeIds verlangen einen festen Namespace-Index (S7-1500: 3). Milo vergibt Indizes der Reihe nach,
        // deshalb vorher Platzhalter eintragen, bis der Namespace des Simulators genau diesen Index bekommt.
        NamespaceTable tabelle = server.getNamespaceTable();
        int platzhalter = 0;
        while (tabelle.toArray().length < namespaceIndex) {
            tabelle.add("urn:innovametall:orbyx:kuppel-sim:platzhalter-" + (++platzhalter));
        }
        namespace = new SpsNamespace(server, nodeIds, abbild);
        if (namespace.getNamespaceIndex().intValue() != namespaceIndex) {
            throw new IllegalStateException("Namespace-Index " + namespace.getNamespaceIndex()
                    + " statt " + namespaceIndex + " – NodeIds aus gateway.yaml passen nicht");
        }

        takt = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "sim-takt");
            t.setDaemon(true);
            return t;
        });
    }

    public void start() throws Exception {
        namespace.startup();
        server.startup().get(10, TimeUnit.SECONDS);
        double dt = config.taktMs() / 1000.0 * config.zeitfaktor();
        takt.scheduleAtFixedRate(() -> schritt(dt), 0, config.taktMs(), TimeUnit.MILLISECONDS);
        LOG.info("SPS-Simulator läuft: {} (Zeitfaktor {}, Handshake: {} setzt zurück, Auslösung {}, Shutter {})",
                endpointUrl(), config.zeitfaktor(), config.handshake().startbitsRuecksetzen(),
                config.handshake().ausloesung(), config.shutter().betrieb());
    }

    private void schritt(double dt) {
        try {
            namespace.lesen();
            modell.takt(abbild, namespace.stoerungen(), dt);
            namespace.schreiben();
        } catch (RuntimeException e) {
            // Ein Fehler im Takt darf den Simulator nicht still anhalten
            LOG.error("Fehler im Simulationstakt", e);
        }
    }

    public String endpointUrl() {
        return "opc.tcp://" + config.opcua().hostname() + ":" + config.opcua().port();
    }

    public KuppelModell modell() {
        return modell;
    }

    /** Prozessabbild (Werte aller DB-Variablen, Befehlsprotokoll) – für die Webseite des Simulators. */
    public Prozessabbild abbild() {
        return abbild;
    }

    /** Aktuell eingeschaltete Störungen (auch die per OPC UA geschalteten). */
    public Set<Stoerung> aktiveStoerungen() {
        return namespace.stoerungen();
    }

    /** Störung ein-/ausschalten (gleiche Wirkung wie der Schalter im OPC-UA-Ordner {@code Simulator}). */
    public void stoerung(Stoerung stoerung, boolean aktiv) {
        namespace.stoerungSetzen(stoerung, aktiv);
        LOG.info("Störung {} {}", stoerung, aktiv ? "EIN" : "AUS");
    }

    @Override
    public void close() {
        takt.shutdownNow();
        try {
            server.shutdown().get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            LOG.warn("Server ließ sich nicht sauber beenden: {}", e.getMessage());
        }
        namespace.shutdown();
        LOG.info("SPS-Simulator beendet");
    }

    private static int einheitlicherNamespaceIndex(Map<String, Map<String, String>> nodeIds) {
        if (nodeIds.isEmpty()) {
            throw new IllegalArgumentException("plc.nodes ist leer – keine Variablen zu simulieren");
        }
        Set<Integer> indizes = new HashSet<>();
        nodeIds.values().forEach(vars -> vars.values()
                .forEach(id -> indizes.add(NodeId.parse(id).getNamespaceIndex().intValue())));
        if (indizes.size() != 1) {
            throw new IllegalArgumentException("Alle NodeIds müssen denselben Namespace-Index haben, gefunden: " + indizes);
        }
        int index = indizes.iterator().next();
        if (index < 2) {
            throw new IllegalArgumentException("Namespace-Index " + index + " ist für den Server reserviert");
        }
        return index;
    }
}
