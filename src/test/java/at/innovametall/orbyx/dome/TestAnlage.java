package at.innovametall.orbyx.dome;

import at.innovametall.orbyx.config.ConfigException;
import at.innovametall.orbyx.config.ConfigLoader;
import at.innovametall.orbyx.config.GatewayConfig;
import at.innovametall.orbyx.plc.FakeSps;
import at.innovametall.orbyx.plc.SpsZustand;

import java.nio.file.Path;
import java.util.List;

/** Testhilfe: eine "gesunde" Anlage als {@link FakeSps} und die ausgelieferte Config. */
public final class TestAnlage {

    private TestAnlage() {
    }

    /** Verbunden, kein Alarm, Remote, bereit, Luke zu, Wetter OK, Kuppel auf 0°, Shutter zu, alles aus. */
    public static FakeSps gesund() {
        FakeSps sps = new FakeSps();
        for (Geraet g : Geraet.values()) {
            sps.rueckmeldung(g.befehl(), g.rueckmeldung()).wert(g.befehl(), false).wert(g.rueckmeldung(), false);
        }
        for (String bit : List.of(Db.START_DREHEN, Db.STOPP_DREHEN, Db.STOPP_SHUTTER, Db.REFERENZIEREN,
                Db.SHUTTER_OPEN, Db.SHUTTER_CLOSE, Db.RESET, Db.LOCAL_ANWAEHLEN, Db.REMOTE_ANWAEHLEN)) {
            sps.wert(bit, false);
        }
        sps.wert(Db.NOT_HALT, true).wert(Db.SUMMENALARM, false).wert(Db.SUMMENWARNUNG, false)
                .wert(Db.SICHERHEITSLUKE, true).wert(Db.WETTERSTATION, true)
                .wert(Db.REMOTE_AKTIV, true).wert(Db.LOCAL_AKTIV, false).wert(Db.BEREIT, true)
                .wert(Db.REFERENZIERT, true).wert(Db.DREHEN_BEWEGUNG, false).wert(Db.SHUTTER_BEWEGUNG, false)
                .wert(Db.IST_POS_DREHEN, 0).wert(Db.IST_POS_SHUTTER, 0)
                .wert(Db.TEMPERATUR_OBEN, 125)
                .zustand(SpsZustand.VERBUNDEN);
        return sps;
    }

    /** Die ausgelieferte {@code config/gateway.yaml} (ohne Umgebungsvariablen). */
    public static GatewayConfig config() {
        try {
            return new ConfigLoader(n -> null).load(Path.of("config", "gateway.yaml"));
        } catch (ConfigException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Variablenname für Tests außerhalb von {@code dome}, z. B. "NOT_HALT" -> "OUT_Status.bNotHalt". */
    public static String variable(String name) {
        try {
            return (String) Db.class.getDeclaredField(name).get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException(name, e);
        }
    }
}
