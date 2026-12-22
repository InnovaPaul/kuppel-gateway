package at.innovametall.orbyx.sim;

/**
 * Störungen, die sich im Simulator gezielt auslösen lassen (OPC-UA-Ordner {@code Simulator}, aus Tests oder UaExpert).
 *
 * <p>Die Bits im Alarm-/Warnword sind eine <b>Simulator-eigene Belegung</b>; die echte Belegung der SPS ist noch offen.
 */
public enum Stoerung {
    /** Not-Halt ausgelöst: {@code bNotHalt = 0}, Alarm-Bit 0. */
    NOT_HALT("NotHaltAusgeloest", 0),
    /** Sicherheitsluke offen: {@code bSicherheitsluke = 0}, Alarm-Bit 1. */
    SICHERHEITSLUKE_OFFEN("SicherheitslukeOffen", 1),
    /** Allgemeiner Alarm der SPS: Alarm-Bit 2. */
    SUMMENALARM("Summenalarm", 2),
    /** Drehantrieb bewegt sich nicht, obwohl er soll (z. B. Eis, Schnee); nach {@code drehen.blockierAlarmNachS} Alarm-Bit 3. */
    ANTRIEB_BLOCKIERT("AntriebBlockiert", -1),
    /** Shutter bewegt sich nicht (z. B. Eis, Endschalter, Kette); nach {@code drehen.blockierAlarmNachS} Alarm-Bit 4. */
    SHUTTER_KLEMMT("ShutterKlemmt", -1),
    /** Wetterstation meldet „nicht OK“: {@code bWetterstation = 0}, Warnung (Warn-Bit 0), kein Alarm. */
    WETTERSTATION_NICHT_OK("WetterstationNichtOk", -1),
    /** Livebit bleibt stehen (SPS „hängt“). */
    LIVEBIT_EINGEFROREN("LivebitEingefroren", -1);

    /** Alarm-Bit für den blockierten Antrieb (wird erst nach Ablauf der Zeit gesetzt). */
    public static final int ALARM_BIT_BLOCKIERT = 3;
    /** Alarm-Bit für den klemmenden Shutter (wird erst nach Ablauf der Zeit gesetzt). */
    public static final int ALARM_BIT_SHUTTER_KLEMMT = 4;
    /** Warn-Bit für Wetterstation nicht OK. */
    public static final int WARN_BIT_WETTER = 0;

    private final String knotenName;
    private final int alarmBit;

    Stoerung(String knotenName, int alarmBit) {
        this.knotenName = knotenName;
        this.alarmBit = alarmBit;
    }

    /** Name der Variable im OPC-UA-Ordner {@code Simulator}. */
    public String knotenName() {
        return knotenName;
    }

    /** Bit im Alarmword oder -1, wenn die Störung keinen sofortigen Alarm auslöst. */
    public int alarmBit() {
        return alarmBit;
    }
}
