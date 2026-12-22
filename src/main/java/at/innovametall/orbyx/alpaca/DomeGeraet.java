package at.innovametall.orbyx.alpaca;

import at.innovametall.orbyx.dome.Auftraggeber;
import at.innovametall.orbyx.dome.Kuppel;
import at.innovametall.orbyx.dome.KuppelStatus;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Alpaca Dome (IDomeV3) auf die {@link Kuppel}.
 *
 * <p>Unterstützt: SlewToAzimuth, AbortSlew, FindHome, OpenShutter, CloseShutter, Azimuth, Slewing, AtHome,
 * ShutterStatus. Nicht unterstützt (Can... = false, NotImplemented): Park/SetPark/AtPark, Altitude, SyncToAzimuth,
 * Slaved (Lesen liefert false). Sicherheitsprüfungen macht {@code dome}; abgelehnte Befehle werden zu
 * NotConnected / InvalidValue / InvalidOperation, SPS-Fehler zu 0x500.
 */
final class DomeGeraet extends AlpacaGeraet {

    DomeGeraet(Kuppel kuppel, int nummer, String anlage, String version) {
        super(kuppel, "dome", nummer, "Orbyx Kuppel", "Sternwarten-Kuppel mit einem Shutter (SPS S7-1500)",
                anlage, version);
    }

    @Override
    int schnittstellenVersion() {
        return 3;
    }

    @Override
    Object geraetGet(String methode, AlpacaParameter p) {
        return switch (methode) {
            // Fähigkeiten: ohne Verbindung abfragbar
            case "canfindhome", "cansetazimuth", "cansetshutter" -> true;
            case "canpark", "cansetaltitude", "cansetpark", "canslave", "cansyncazimuth" -> false;
            case "altitude" -> throw AlpacaFehler.nichtImplementiert("Altitude");
            case "atpark" -> throw AlpacaFehler.nichtImplementiert("AtPark");
            case "athome" -> status().atHome();
            case "azimuth" -> {
                Double az = status().azimutGrad();
                if (az == null) throw AlpacaFehler.ungueltigeOperation("Azimut unbekannt");
                yield az;
            }
            case "shutterstatus" -> status().shutterStatus().alpacaWert();
            case "slewing" -> status().slewing();
            case "slaved" -> {
                verbundenPruefen();
                yield false;
            }
            default -> throw unbekannt(methode);
        };
    }

    @Override
    Object geraetPut(String methode, AlpacaParameter p, Auftraggeber von) {
        switch (methode) {
            case "slewtoazimuth" -> {
                double az = p.zahl("Azimuth");
                verbundenPruefen();
                AlpacaFehler.pruefen(kuppel.slewToAzimuth(az, von));
            }
            case "abortslew" -> {
                verbundenPruefen();
                AlpacaFehler.pruefen(kuppel.abortSlew(von));
            }
            case "findhome" -> {
                verbundenPruefen();
                AlpacaFehler.pruefen(kuppel.findHome(von));
            }
            case "openshutter" -> {
                verbundenPruefen();
                AlpacaFehler.pruefen(kuppel.openShutter(von));
            }
            case "closeshutter" -> {
                verbundenPruefen();
                AlpacaFehler.pruefen(kuppel.closeShutter(von));
            }
            case "slaved" -> {
                if (p.bool("Slaved")) throw AlpacaFehler.nichtImplementiert("Slaved");
                verbundenPruefen();
            }
            case "park" -> throw AlpacaFehler.nichtImplementiert("Park");
            case "setpark" -> throw AlpacaFehler.nichtImplementiert("SetPark");
            case "slewtoaltitude" -> throw AlpacaFehler.nichtImplementiert("SlewToAltitude");
            case "synctoazimuth" -> throw AlpacaFehler.nichtImplementiert("SyncToAzimuth");
            default -> throw unbekannt(methode);
        }
        return KEIN_WERT;
    }

    @Override
    Map<String, Object> geraeteZustand() {
        KuppelStatus s = kuppel.status();
        Map<String, Object> z = new LinkedHashMap<>();
        z.put("AtHome", s.atHome());
        if (s.azimutGrad() != null) z.put("Azimuth", s.azimutGrad());
        z.put("ShutterStatus", s.shutterStatus().alpacaWert());
        z.put("Slewing", s.slewing());
        return z;
    }

    /** Status nur, wenn verbunden (sonst NotConnected statt veralteter Werte). */
    private KuppelStatus status() {
        verbundenPruefen();
        return kuppel.status();
    }
}
