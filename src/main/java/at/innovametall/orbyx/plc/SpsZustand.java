package at.innovametall.orbyx.plc;

/** Zustand der Verbindung zur SPS. Nur {@link #VERBUNDEN} bedeutet: Werte sind gültig, Schreiben ist möglich. */
public enum SpsZustand {
    /** Keine OPC-UA-Sitzung; das Gateway versucht laufend, sich zu verbinden. Keine Werte. */
    GETRENNT,
    /** Sitzung steht, Werte werden geholt; es fehlt noch ein Livebit-Wechsel als Lebenszeichen der SPS. */
    VERBINDET,
    /** Sitzung steht und das Livebit der SPS wechselt. */
    VERBUNDEN,
    /** Sitzung steht, aber das Livebit der SPS hat sich zu lange nicht geändert (SPS hängt?). Werte ungültig. */
    LIVEBIT_AUSGEFALLEN
}
