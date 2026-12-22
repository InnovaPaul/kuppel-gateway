package at.innovametall.orbyx.sim;

/** Schlüssel der DB-Variablen im {@link Prozessabbild} ({@code "Struktur.variable"}, Namen wie im DB). */
public final class Db {

    private Db() {
    }

    // IN_Steuerung (Gateway -> SPS)
    public static final String IN_RESET = "IN_Steuerung.bReset";
    public static final String IN_START_DREHEN = "IN_Steuerung.bStartPositionierungDrehen";
    public static final String IN_STOPP_DREHEN = "IN_Steuerung.bStoppPositionierungDrehen";
    public static final String IN_START_SHUTTER = "IN_Steuerung.bStartPositionierungShutter";
    public static final String IN_STOPP_SHUTTER = "IN_Steuerung.bStoppPositionierungDrehenShutter";
    public static final String IN_REFERENZIEREN = "IN_Steuerung.bDrehantriebNullen/Referenzieren";
    public static final String IN_LUEFTER = "IN_Steuerung.bLüfterEin";
    public static final String IN_LICHT_KUPPEL_WEISS = "IN_Steuerung.bLichtKuppelWeißEinAus";
    public static final String IN_LICHT_KUPPEL_ROT = "IN_Steuerung.bLichtKuppelRotEinAus";
    public static final String IN_LICHT_CONTAINER_WEISS = "IN_Steuerung.bLichtContainerWeißEinAus";
    public static final String IN_LICHT_CONTAINER_ROT = "IN_Steuerung.bLichtContainerRotEinAus";
    public static final String IN_HEIZUNG = "IN_Steuerung.bHeizungEin";
    public static final String IN_LOCAL = "IN_Steuerung.bLocalBetriebAnwählen";
    public static final String IN_REMOTE = "IN_Steuerung.bRemoteBetriebAnwählen";
    public static final String IN_SHUTTER_OPEN = "IN_Steuerung.bShutter_open";
    public static final String IN_SHUTTER_CLOSE = "IN_Steuerung.bShutter_close";

    public static final String SOLL_POS_DREHEN = "IN_SollwerteDrehen.diPositionDrehen";
    public static final String SOLL_V_DREHEN = "IN_SollwerteDrehen.iGeschwindigkeitDrehen";
    public static final String SOLL_POS_SHUTTER = "IN_SollwerteShutter.diPositionShutter";
    public static final String SOLL_V_SHUTTER = "IN_SollwerteShutter.iGeschwindigkeitShutter";

    // OUT_Status (SPS -> Gateway)
    public static final String LIVEBIT = "OUT_Status.bLivebit";
    public static final String BEREIT = "OUT_Status.bBereit";
    public static final String SUMMENALARM = "OUT_Status.bSummenalarm";
    public static final String SUMMENWARNUNG = "OUT_Status.bSummenwarnung";
    public static final String ST_DREHEN_BEWEGUNG = "OUT_Status.bDrehenBewegung";
    public static final String ST_DREHEN_IN_POS = "OUT_Status.bDrehenInPosition";
    public static final String ST_SHUTTER_BEWEGUNG = "OUT_Status.bShutterBewegung";
    public static final String ST_SHUTTER_IN_POS = "OUT_Status.bShutterInPosition";
    public static final String REFERENZIERT = "OUT_Status.bDrehantriebGenullt/referenziert";
    public static final String LUEFTER = "OUT_Status.bLüfterEin/Aus";
    public static final String SICHERHEITSLUKE = "OUT_Status.bSicherheitsluke";
    public static final String NOT_HALT = "OUT_Status.bNotHalt";
    public static final String WETTERSTATION = "OUT_Status.bWetterstation";
    public static final String LICHT_KUPPEL_WEISS = "OUT_Status.bLichtKuppelWeiß";
    public static final String LICHT_KUPPEL_ROT = "OUT_Status.bLichtKuppelRot";
    public static final String LICHT_CONTAINER_WEISS = "OUT_Status.bLichtContainerWeiß";
    public static final String LICHT_CONTAINER_ROT = "OUT_Status.bLichtContainerRot";
    public static final String ALARMWORD = "OUT_Status.wAlarmword";
    public static final String WARNWORD = "OUT_Status.wWarnword";
    public static final String HEIZUNG = "OUT_Status.bHeizungEin/Aus";
    public static final String LOCAL_AKTIV = "OUT_Status.bLocalBetriebAktiv";
    public static final String REMOTE_AKTIV = "OUT_Status.bRemoteBetriebAktiv";

    public static final String IST_POS_DREHEN = "OUT_IstwerteDrehen.diPositionDrehen";
    public static final String IST_V_DREHEN = "OUT_IstwerteDrehen.iGeschwindigkeitDrehen";
    public static final String IST_DREHEN_BEWEGUNG = "OUT_IstwerteDrehen.bDrehenBewegung";
    public static final String IST_DREHEN_IN_POS = "OUT_IstwerteDrehen.bDrehenInPosition";

    public static final String IST_POS_SHUTTER = "OUT_IstwerteShutter.diPositionShutter";
    public static final String IST_V_SHUTTER = "OUT_IstwerteShutter.iGeschwindigkeitShutter";
    public static final String IST_SHUTTER_BEWEGUNG = "OUT_IstwerteShutter.bShutterBewegung";
    public static final String IST_SHUTTER_IN_POS = "OUT_IstwerteShutter.bShutterInPosition";

    public static final String FEUCHTE_OBEN = "OUT_IO.iLuftfeuchtigkeitOben";
    public static final String FEUCHTE_UNTEN = "OUT_IO.iLuftfeuchtigkeitUnten";
    public static final String TEMPERATUR_OBEN = "OUT_IO.iTemperaturOben";
    public static final String TEMPERATUR_UNTEN = "OUT_IO.iTemperaturUnten";
}
