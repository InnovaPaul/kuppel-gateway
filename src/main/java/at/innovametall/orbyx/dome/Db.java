package at.innovametall.orbyx.dome;

/**
 * Namen der SPS-Variablen ({@code Struktur.Variable}, wie unter {@code plc.nodes} in der Config).
 * Nur Namen – die NodeIds stehen ausschließlich in der Config (Regel 3).
 */
final class Db {

    private Db() {
    }

    // IN_Steuerung (Gateway -> SPS)
    static final String START_DREHEN = "IN_Steuerung.bStartPositionierungDrehen";
    static final String STOPP_DREHEN = "IN_Steuerung.bStoppPositionierungDrehen";
    static final String STOPP_SHUTTER = "IN_Steuerung.bStoppPositionierungDrehenShutter";
    static final String REFERENZIEREN = "IN_Steuerung.bDrehantriebNullen/Referenzieren";
    static final String SHUTTER_OPEN = "IN_Steuerung.bShutter_open";
    static final String SHUTTER_CLOSE = "IN_Steuerung.bShutter_close";
    static final String RESET = "IN_Steuerung.bReset";
    static final String LOCAL_ANWAEHLEN = "IN_Steuerung.bLocalBetriebAnwählen";
    static final String REMOTE_ANWAEHLEN = "IN_Steuerung.bRemoteBetriebAnwählen";

    // IN_SollwerteDrehen
    static final String SOLL_POS_DREHEN = "IN_SollwerteDrehen.diPositionDrehen";
    static final String SOLL_V_DREHEN = "IN_SollwerteDrehen.iGeschwindigkeitDrehen";

    // OUT_Status (SPS -> Gateway)
    static final String BEREIT = "OUT_Status.bBereit";
    static final String SUMMENALARM = "OUT_Status.bSummenalarm";
    static final String SUMMENWARNUNG = "OUT_Status.bSummenwarnung";
    static final String DREHEN_BEWEGUNG = "OUT_Status.bDrehenBewegung";
    static final String DREHEN_IN_POSITION = "OUT_Status.bDrehenInPosition";
    static final String SHUTTER_BEWEGUNG = "OUT_Status.bShutterBewegung";
    static final String SHUTTER_IN_POSITION = "OUT_Status.bShutterInPosition";
    static final String REFERENZIERT = "OUT_Status.bDrehantriebGenullt/referenziert";
    static final String SICHERHEITSLUKE = "OUT_Status.bSicherheitsluke"; // 0 = offen
    static final String NOT_HALT = "OUT_Status.bNotHalt";               // 0 = ausgelöst
    static final String WETTERSTATION = "OUT_Status.bWetterstation";    // 0 = nicht OK
    static final String ALARMWORD = "OUT_Status.wAlarmword";
    static final String WARNWORD = "OUT_Status.wWarnword";
    static final String LOCAL_AKTIV = "OUT_Status.bLocalBetriebAktiv";
    static final String REMOTE_AKTIV = "OUT_Status.bRemoteBetriebAktiv";

    // OUT_Istwerte
    static final String IST_POS_DREHEN = "OUT_IstwerteDrehen.diPositionDrehen";
    static final String IST_V_DREHEN = "OUT_IstwerteDrehen.iGeschwindigkeitDrehen";
    static final String IST_POS_SHUTTER = "OUT_IstwerteShutter.diPositionShutter";
    static final String IST_V_SHUTTER = "OUT_IstwerteShutter.iGeschwindigkeitShutter";

    // OUT_IO
    static final String TEMPERATUR_OBEN = "OUT_IO.iTemperaturOben";
    static final String TEMPERATUR_UNTEN = "OUT_IO.iTemperaturUnten";
    static final String FEUCHTE_OBEN = "OUT_IO.iLuftfeuchtigkeitOben";
    static final String FEUCHTE_UNTEN = "OUT_IO.iLuftfeuchtigkeitUnten";
}
