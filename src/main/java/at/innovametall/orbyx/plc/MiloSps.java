package at.innovametall.orbyx.plc;

import at.innovametall.orbyx.config.PlcConfig;
import org.eclipse.milo.opcua.sdk.client.OpcUaClient;
import org.eclipse.milo.opcua.sdk.client.SessionActivityListener;
import org.eclipse.milo.opcua.sdk.client.UaSession;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaMonitoredItem;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaSubscription;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.security.SecurityPolicy;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.enumerated.TimestampsToReturn;
import org.eclipse.milo.opcua.stack.core.util.EndpointUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.uint;

/**
 * SPS-Zugriff über OPC UA mit Eclipse Milo.
 *
 * <ul>
 *   <li>Verbindet sich im Hintergrund und versucht es bis zum Erfolg alle {@code plc.reconnectDelayMs} erneut;
 *       danach übernimmt Milo das Wiederverbinden. Nach jeder (Wieder-)Verbindung: alle Werte lesen und ein
 *       frisches Abonnement auf alle Variablen anlegen.</li>
 *   <li>Verbindungsverlust: alle Werte sofort verworfen, Zustand {@link SpsZustand#GETRENNT}.</li>
 *   <li>Livebit-Überwachung: {@link SpsZustand#VERBUNDEN} erst nach einem Wechsel von {@code OUT_Status.bLivebit};
 *       bleibt es länger als {@code plc.livebitTimeoutMs} stehen: {@link SpsZustand#LIVEBIT_AUSGEFALLEN}.</li>
 *   <li>Schreiben nur bei {@link SpsZustand#VERBUNDEN}, nie im Nur-Lese-Modus, nie wiederholt, strikt seriell.</li>
 * </ul>
 */
public final class MiloSps implements Sps {

    /** Livebit der SPS (Pflichtvariable für die Überwachung). */
    public static final String LIVEBIT_SPS = "OUT_Status.bLivebit";
    /** Livebit des Gateways an die SPS (nur mit {@code plc.gatewayLivebit: true}). */
    public static final String LIVEBIT_GATEWAY = "IN_Steuerung.bLivebit";

    private static final Logger LOG = LoggerFactory.getLogger(MiloSps.class);

    private final PlcConfig config;
    private final Map<String, NodeId> nodeIds = new LinkedHashMap<>();
    private final Map<String, VariablenTyp> typen = new LinkedHashMap<>();
    private final Map<String, Object> werte = new ConcurrentHashMap<>();
    private final List<SpsBeobachter> beobachter = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService ablauf;
    private final Object schreibSperre = new Object();

    private volatile SpsZustand zustand = SpsZustand.GETRENNT;
    private volatile OpcUaClient client;
    private volatile OpcUaSubscription abo;
    private volatile boolean sitzungAktiv;
    private volatile boolean beendet;
    private volatile Object letztesLivebit;
    private volatile long letzterLivebitWechsel = System.nanoTime();
    private volatile boolean gatewayLivebit;
    private volatile String letzterVerbindungsfehler = "";

    public MiloSps(PlcConfig config) {
        this.config = Objects.requireNonNull(config);
        config.nodes().forEach((struktur, vars) -> vars.forEach((variable, nodeId) -> {
            String schluessel = struktur + "." + variable;
            nodeIds.put(schluessel, NodeId.parse(nodeId));
            typen.put(schluessel, VariablenTyp.ausName(variable));
        }));
        if (!nodeIds.containsKey(LIVEBIT_SPS)) {
            throw new IllegalArgumentException("plc.nodes muss " + LIVEBIT_SPS + " enthalten (Livebit-Überwachung)");
        }
        ablauf = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "sps");
            t.setDaemon(true);
            return t;
        });
    }

    // ---- Sps -----------------------------------------------------------------------------------------

    @Override
    public void start() {
        LOG.info("SPS-Verbindung zu {} (Nur-Lese-Modus: {}, {} Variablen)",
                config.endpointUrl(), config.readOnly(), nodeIds.size());
        ablauf.execute(this::verbinden);
        ablauf.scheduleWithFixedDelay(this::livebitPruefen, 100, 100, TimeUnit.MILLISECONDS);
        if (config.gatewayLivebit()) {
            if (config.readOnly()) {
                LOG.warn("plc.gatewayLivebit ist an, wird im Nur-Lese-Modus aber nicht geschrieben");
            } else if (!nodeIds.containsKey(LIVEBIT_GATEWAY)) {
                LOG.warn("plc.gatewayLivebit ist an, aber {} fehlt in plc.nodes", LIVEBIT_GATEWAY);
            } else {
                ablauf.scheduleAtFixedRate(this::gatewayLivebitSenden, 1, 1, TimeUnit.SECONDS);
            }
        }
    }

    @Override
    public SpsZustand zustand() {
        return zustand;
    }

    @Override
    public SpsAbbild abbild() {
        return new SpsAbbild(werte, zustand, Instant.now());
    }

    @Override
    public void beobachten(SpsBeobachter b) {
        beobachter.add(Objects.requireNonNull(b));
    }

    @Override
    public SchreibErgebnis schreiben(String schluessel, Object wert) {
        synchronized (schreibSperre) {
            SchreibErgebnis e = schreibenIntern(schluessel, wert);
            boolean leise = LIVEBIT_GATEWAY.equals(schluessel) && e.ok();
            if (!leise) {
                if (e.ok()) {
                    LOG.info("SPS schreiben {} = {}: OK", schluessel, wert);
                } else {
                    LOG.warn("SPS schreiben {} = {}: {} – {}", schluessel, wert, e.status(), e.grund());
                }
            }
            return e;
        }
    }

    private SchreibErgebnis schreibenIntern(String schluessel, Object wert) {
        if (config.readOnly()) {
            return SchreibErgebnis.abgelehnt(schluessel, "Nur-Lese-Modus (plc.readOnly)");
        }
        NodeId id = nodeIds.get(schluessel);
        if (id == null) {
            return SchreibErgebnis.abgelehnt(schluessel, "Variable nicht in plc.nodes konfiguriert");
        }
        if (!schluessel.startsWith("IN_")) {
            return SchreibErgebnis.abgelehnt(schluessel, "nur IN_*-Variablen dürfen geschrieben werden");
        }
        SpsZustand z = zustand;
        OpcUaClient c = client;
        if (z != SpsZustand.VERBUNDEN || c == null) {
            return SchreibErgebnis.abgelehnt(schluessel, "keine gültige Verbindung zur SPS (Zustand " + z + ")");
        }
        Object gewandelt;
        try {
            gewandelt = typen.get(schluessel).wandelnStreng(wert);
        } catch (IllegalArgumentException ex) {
            return SchreibErgebnis.abgelehnt(schluessel, "ungültiger Wert: " + ex.getMessage());
        }
        try {
            StatusCode sc = c.writeValues(List.of(id), List.of(DataValue.valueOnly(new Variant(gewandelt)))).get(0);
            return sc.isGood() ? SchreibErgebnis.ok(schluessel) : SchreibErgebnis.fehler(schluessel, "SPS meldet " + sc);
        } catch (UaException | RuntimeException ex) {
            return SchreibErgebnis.fehler(schluessel, "Schreiben fehlgeschlagen: " + ex.getMessage());
        }
    }

    @Override
    public void close() {
        beendet = true;
        ablauf.shutdownNow();
        OpcUaClient c = client;
        client = null;
        if (c != null) {
            try {
                c.disconnect();
            } catch (UaException | RuntimeException e) {
                LOG.debug("Trennen: {}", e.getMessage());
            }
        }
        sitzungAktiv = false;
        werteVerwerfen();
        zustandSetzen(SpsZustand.GETRENNT, "Gateway beendet");
    }

    // ---- Verbindung ----------------------------------------------------------------------------------

    /** Erster Verbindungsaufbau; bei Fehler erneut nach {@code reconnectDelayMs}. Danach verbindet Milo neu. */
    private void verbinden() {
        if (beendet) return;
        OpcUaClient neu = null;
        try {
            neu = clientErstellen();
            neu.addSessionActivityListener(new SessionActivityListener() {
                @Override
                public void onSessionActive(UaSession session) {
                    sitzungAktiv = true;
                    ablauf.execute(MiloSps.this::sitzungEinrichten);
                }

                @Override
                public void onSessionInactive(UaSession session) {
                    sitzungAktiv = false;
                    werteVerwerfen();
                    if (beendet) return; // regulär beendet: close() meldet GETRENNT selbst
                    zustandSetzen(SpsZustand.GETRENNT, "OPC-UA-Sitzung verloren – Milo verbindet neu");
                }
            });
            client = neu;
            neu.connect();
            letzterVerbindungsfehler = "";
        } catch (UaException | RuntimeException e) {
            client = null;
            if (neu != null) {
                try {
                    neu.disconnect();
                } catch (UaException | RuntimeException ignoriert) {
                    // Aufräumen nach fehlgeschlagenem Verbinden
                }
            }
            String text = e.getMessage();
            if (!Objects.equals(text, letzterVerbindungsfehler)) {
                LOG.warn("SPS nicht erreichbar ({}): {} – neuer Versuch alle {} ms",
                        config.endpointUrl(), text, config.reconnectDelayMs());
                letzterVerbindungsfehler = text;
            }
            if (!beendet) {
                ablauf.schedule(this::verbinden, config.reconnectDelayMs(), TimeUnit.MILLISECONDS);
            }
        }
    }

    private OpcUaClient clientErstellen() throws UaException {
        String host = EndpointUtil.getHost(config.endpointUrl());
        int port = EndpointUtil.getPort(config.endpointUrl());
        return OpcUaClient.create(
                config.endpointUrl(),
                endpunkte -> endpunkte.stream()
                        .filter(e -> SecurityPolicy.None.getUri().equals(e.getSecurityPolicyUri()))
                        .findFirst()
                        // Die SPS meldet evtl. einen anderen Hostnamen; wir bleiben bei der konfigurierten Adresse
                        .map(e -> EndpointUtil.updateUrl(e, host, port)),
                transport -> transport.setConnectTimeout(uint(config.requestTimeoutMs())),
                cfg -> cfg
                        .setApplicationName(LocalizedText.english("Orbyx Kuppel-Gateway"))
                        .setApplicationUri("urn:innovametall:orbyx:kuppel-gateway")
                        .setRequestTimeout(uint(config.requestTimeoutMs())));
    }

    /** Nach jeder (Wieder-)Verbindung: Werte lesen und Abonnement neu anlegen. */
    private void sitzungEinrichten() {
        OpcUaClient c = client;
        if (beendet || c == null || !sitzungAktiv) return;
        zustandSetzen(SpsZustand.VERBINDET, "OPC-UA-Sitzung aktiv, lese Werte");
        try {
            letztesLivebit = null;
            altesAboEntfernen();
            List<String> schluessel = new ArrayList<>(nodeIds.keySet());
            List<NodeId> ids = schluessel.stream().map(nodeIds::get).toList();
            List<DataValue> gelesen = c.readValues(0, TimestampsToReturn.Neither, ids);
            for (int i = 0; i < schluessel.size(); i++) {
                wertUebernehmen(schluessel.get(i), gelesen.get(i));
            }
            letztesLivebit = werte.get(LIVEBIT_SPS);
            letzterLivebitWechsel = System.nanoTime();

            OpcUaSubscription neu = new OpcUaSubscription(c, (double) config.samplingIntervalMs());
            neu.create();
            List<OpcUaMonitoredItem> items = new ArrayList<>();
            for (String s : schluessel) {
                OpcUaMonitoredItem item = OpcUaMonitoredItem.newDataItem(nodeIds.get(s));
                item.setSamplingInterval(config.samplingIntervalMs());
                item.setDataValueListener((it, dv) -> wertUebernehmen(s, dv));
                items.add(item);
            }
            neu.addMonitoredItems(items);
            neu.synchronizeMonitoredItems();
            abo = neu;
            long fehlend = items.stream()
                    .filter(i -> i.getCreateResult().map(StatusCode::isBad).orElse(true)).count();
            if (fehlend > 0) {
                LOG.warn("{} von {} Variablen konnten nicht abonniert werden (NodeIds prüfen)", fehlend, items.size());
            }
            LOG.info("SPS-Werte gelesen und abonniert ({} Variablen), warte auf Livebit", items.size() - fehlend);
        } catch (Exception e) {
            if (beendet) return;
            LOG.error("Einrichten nach Verbindung fehlgeschlagen: {} – neuer Versuch in {} ms",
                    e.getMessage(), config.reconnectDelayMs());
            werteVerwerfen();
            if (!beendet && sitzungAktiv) {
                ablauf.schedule(this::sitzungEinrichten, config.reconnectDelayMs(), TimeUnit.MILLISECONDS);
            }
        }
    }

    private void altesAboEntfernen() {
        OpcUaSubscription alt = abo;
        abo = null;
        if (alt != null) {
            try {
                alt.delete();
            } catch (Exception e) {
                LOG.debug("Altes Abonnement nicht entfernt: {}", e.getMessage());
            }
        }
    }

    // ---- Werte und Livebit ---------------------------------------------------------------------------

    private void wertUebernehmen(String schluessel, DataValue dv) {
        if (!sitzungAktiv || beendet) return;
        Object neu = dv != null && dv.getStatusCode() != null && dv.getStatusCode().isGood()
                && dv.getValue() != null ? dv.getValue().getValue() : null;
        Object alt = neu == null ? werte.remove(schluessel) : werte.put(schluessel, neu);
        if (neu == null && alt != null) {
            LOG.warn("Wert {} ungültig: {}", schluessel, dv == null ? "kein Wert" : dv.getStatusCode());
        }
        if (LIVEBIT_SPS.equals(schluessel) && neu != null && !neu.equals(letztesLivebit)) {
            // Der erste Wert nach dem Verbinden ist nur die Vergleichsbasis, kein Wechsel
            boolean echterWechsel = letztesLivebit != null;
            letztesLivebit = neu;
            letzterLivebitWechsel = System.nanoTime();
            if (echterWechsel
                    && (zustand == SpsZustand.VERBINDET || zustand == SpsZustand.LIVEBIT_AUSGEFALLEN)) {
                zustandSetzen(SpsZustand.VERBUNDEN, "Livebit der SPS wechselt");
            }
        }
        if (!Objects.equals(alt, neu)) {
            for (SpsBeobachter b : beobachter) {
                try {
                    b.wertGeaendert(schluessel, neu);
                } catch (RuntimeException e) {
                    LOG.error("Beobachter-Fehler bei {}", schluessel, e);
                }
            }
        }
    }

    private void livebitPruefen() {
        SpsZustand z = zustand;
        if (z != SpsZustand.VERBUNDEN && z != SpsZustand.VERBINDET) return;
        long stillMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - letzterLivebitWechsel);
        if (stillMs > config.livebitTimeoutMs() && abo != null) {
            zustandSetzen(SpsZustand.LIVEBIT_AUSGEFALLEN,
                    "Livebit der SPS seit " + stillMs + " ms unverändert (Grenze " + config.livebitTimeoutMs() + " ms)");
        }
    }

    private void gatewayLivebitSenden() {
        if (zustand != SpsZustand.VERBUNDEN) return;
        gatewayLivebit = !gatewayLivebit;
        schreiben(LIVEBIT_GATEWAY, gatewayLivebit);
    }

    private void werteVerwerfen() {
        letztesLivebit = null;
        List<String> weg = new ArrayList<>(werte.keySet());
        werte.clear();
        for (String s : weg) {
            for (SpsBeobachter b : beobachter) {
                try {
                    b.wertGeaendert(s, null);
                } catch (RuntimeException e) {
                    LOG.error("Beobachter-Fehler bei {}", s, e);
                }
            }
        }
    }

    private synchronized void zustandSetzen(SpsZustand neu, String grund) {
        SpsZustand alt = zustand;
        if (alt == neu) return;
        zustand = neu;
        if (neu == SpsZustand.VERBUNDEN) {
            LOG.info("SPS-Zustand {} -> {}: {}", alt, neu, grund);
        } else if (neu == SpsZustand.VERBINDET) {
            LOG.info("SPS-Zustand {} -> {}: {}", alt, neu, grund);
        } else {
            LOG.warn("SPS-Zustand {} -> {}: {}", alt, neu, grund);
        }
        for (SpsBeobachter b : beobachter) {
            try {
                b.zustandGeaendert(alt, neu);
            } catch (RuntimeException e) {
                LOG.error("Beobachter-Fehler bei Zustandswechsel", e);
            }
        }
    }
}
