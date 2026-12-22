package at.innovametall.orbyx.dome;

import java.time.Instant;
import java.util.Map;

/**
 * Status der Kuppel in echten Einheiten (°, °/s, °C, %). Unbekannte Werte sind {@code null}.
 * Gilt nur, wenn {@link #gueltig()} – sonst sind die Werte veraltet bzw. leer.
 *
 * @param gueltig          SPS verbunden und Livebit in Ordnung
 * @param spsZustand       Zustand der SPS-Verbindung
 * @param azimutGrad       Ist-Azimut 0 ≤ x < 360
 * @param sollAzimutGrad   zuletzt an die SPS geschriebener Soll-Azimut
 * @param drehenBewegung   Drehantrieb bewegt sich
 * @param shutterGrad      Ist-Position des Shutters
 * @param shutterBewegung  Shutter bewegt sich
 * @param shutterStatus    abgeleiteter Zustand (Alpaca ShutterStatus)
 * @param slewing          Drehen oder Shutter bewegt sich (Alpaca Slewing)
 * @param referenziert     Drehantrieb genullt/referenziert
 * @param atHome           referenziert, steht und auf der Home-Position (Toleranz aus der Config)
 * @param bereit           SPS meldet bereit
 * @param remote           Remote-Betrieb aktiv
 * @param local            Local-Betrieb aktiv
 * @param notHaltAusgeloest Not-Halt ausgelöst
 * @param lukeOffen        Sicherheitsluke offen
 * @param wetterOk         Wetterstation meldet OK
 * @param summenalarm      Summenalarm steht an
 * @param summenwarnung    Summenwarnung steht an
 * @param alarmWord        Alarmword (Belegung offen)
 * @param warnWord         Warnword (Belegung offen)
 * @param geraete          Rückmeldungen Licht, Lüfter, Heizung
 * @param temperaturObenC  Temperatur oben in °C
 * @param temperaturUntenC Temperatur unten in °C
 * @param feuchteObenProzent  Luftfeuchtigkeit oben in %
 * @param feuchteUntenProzent Luftfeuchtigkeit unten in %
 * @param zeit             Zeitpunkt der Aufnahme
 */
public record KuppelStatus(
        boolean gueltig, String spsZustand,
        Double azimutGrad, Double sollAzimutGrad, Boolean drehenBewegung,
        Double shutterGrad, Boolean shutterBewegung, ShutterStatus shutterStatus,
        boolean slewing, Boolean referenziert, boolean atHome,
        Boolean bereit, Boolean remote, Boolean local,
        Boolean notHaltAusgeloest, Boolean lukeOffen, Boolean wetterOk, Boolean summenalarm, Boolean summenwarnung,
        Integer alarmWord, Integer warnWord,
        Map<Geraet, Boolean> geraete,
        Double temperaturObenC, Double temperaturUntenC, Double feuchteObenProzent, Double feuchteUntenProzent,
        Instant zeit) {
}
