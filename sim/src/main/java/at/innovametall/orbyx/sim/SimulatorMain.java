package at.innovametall.orbyx.sim;

import at.innovametall.orbyx.config.ConfigLoader;
import at.innovametall.orbyx.config.GatewayConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;

/**
 * Startet den SPS-Simulator.
 *
 * <p>Aufruf aus der Projektwurzel: {@code .\gradlew.bat :sim:run} oder
 * {@code java -jar sim/build/libs/kuppel-sim-<version>-all.jar [sim/sim.yaml]}. Beenden mit Strg+C.
 */
public final class SimulatorMain {

    private SimulatorMain() {
    }

    public static void main(String[] args) throws Exception {
        // Eigene Logging-Konfiguration (nur Konsole), nicht die des Gateways (die schreibt logs/gateway.log)
        if (System.getProperty("logback.configurationFile") == null) {
            System.setProperty("logback.configurationFile", "logback-sim.xml");
        }
        Logger log = LoggerFactory.getLogger(SimulatorMain.class);

        Path simDatei = Path.of(args.length > 0 ? args[0] : "sim/sim.yaml");
        SimConfig sim = SimConfig.laden(simDatei);
        GatewayConfig gateway = new ConfigLoader().load(Path.of(sim.gatewayConfig()));

        SpsSimulator simulator = new SpsSimulator(sim, gateway.plc());
        SimWeb web = sim.web() == null ? null : new SimWeb(simulator, sim.web());
        CountDownLatch ende = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (web != null) web.close();
            simulator.close();
            ende.countDown();
        }, "sim-ende"));
        simulator.start();
        if (web != null) web.start();
        log.info("Störungen schalten: {}OPC-UA-Ordner \"Simulator\". Beenden mit Strg+C.",
                web == null ? "" : "http://localhost:" + web.port() + "/ oder ");
        ende.await();
    }
}
