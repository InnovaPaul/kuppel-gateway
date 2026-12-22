package at.innovametall.orbyx.plc;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** SPS-Attrappe für Tests ohne OPC UA: Werte und Zustand werden von Hand gesetzt, Beobachter benachrichtigt. */
public final class FakeSps implements Sps {

    private final Map<String, Object> werte = new LinkedHashMap<>();
    private final List<SpsBeobachter> beobachter = new CopyOnWriteArrayList<>();
    private final List<String> geschrieben = new CopyOnWriteArrayList<>();
    private volatile SpsZustand zustand = SpsZustand.GETRENNT;

    public synchronized FakeSps wert(String schluessel, Object wert) {
        werte.put(schluessel, wert);
        beobachter.forEach(b -> b.wertGeaendert(schluessel, wert));
        return this;
    }

    public FakeSps zustand(SpsZustand neu) {
        SpsZustand alt = zustand;
        zustand = neu;
        beobachter.forEach(b -> b.zustandGeaendert(alt, neu));
        return this;
    }

    /** Alle Schreibversuche ("schluessel=wert"), egal ob sie angenommen wurden. */
    public List<String> geschrieben() {
        return List.copyOf(geschrieben);
    }

    @Override
    public void start() {
    }

    @Override
    public SpsZustand zustand() {
        return zustand;
    }

    @Override
    public synchronized SpsAbbild abbild() {
        return new SpsAbbild(werte, zustand, Instant.now());
    }

    @Override
    public void beobachten(SpsBeobachter b) {
        beobachter.add(b);
    }

    @Override
    public SchreibErgebnis schreiben(String schluessel, Object wert) {
        geschrieben.add(schluessel + "=" + wert);
        return SchreibErgebnis.abgelehnt(schluessel, "FakeSps schreibt nicht");
    }

    @Override
    public void close() {
    }
}
