package at.innovametall.orbyx.plc;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * SPS-Attrappe für Tests ohne OPC UA. Werte und Zustand werden von Hand gesetzt, Beobachter benachrichtigt.
 *
 * <p>Schreiben verhält sich wie {@link MiloSps} (nur {@code IN_*}, nur bei VERBUNDEN) und übernimmt den Wert.
 * Wie eine SPS mit Handshake "SPS setzt zurück" quittiert sie gesetzte {@code IN_Steuerung}-Bits sofort
 * ({@link #quittiert(boolean)}), außer Bits mit Rückmeldung ({@link #rueckmeldung(String, String)}): diese
 * bleiben stehen und werden auf die Rückmeldung gespiegelt.
 */
public final class FakeSps implements Sps {

    private final Map<String, Object> werte = new LinkedHashMap<>();
    private final List<SpsBeobachter> beobachter = new CopyOnWriteArrayList<>();
    private final List<String> geschrieben = new CopyOnWriteArrayList<>();
    private final Map<String, String> rueckmeldungen = new ConcurrentHashMap<>();
    private final Set<String> schreibfehler = ConcurrentHashMap.newKeySet();
    private volatile SpsZustand zustand = SpsZustand.GETRENNT;
    private volatile boolean quittiert = true;
    private volatile boolean rueckmeldungAktiv = true;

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

    /** Quittiert die "SPS" Startbits (setzt sie sofort zurück)? Standard ja. */
    public FakeSps quittiert(boolean ja) {
        quittiert = ja;
        return this;
    }

    /** Befehlsbit, das nicht quittiert, sondern auf eine Rückmeldung gespiegelt wird (z. B. Licht). */
    public FakeSps rueckmeldung(String befehl, String rueckmeldung) {
        rueckmeldungen.put(befehl, rueckmeldung);
        return this;
    }

    /** Folgen die Rückmeldungen den Befehlsbits? Standard ja. */
    public FakeSps rueckmeldungAktiv(boolean ja) {
        rueckmeldungAktiv = ja;
        return this;
    }

    /** Schreiben dieser Variable schlägt fehl. */
    public FakeSps schreibfehler(String schluessel) {
        schreibfehler.add(schluessel);
        return this;
    }

    /** Alle Schreibversuche ("schluessel=wert") in Reihenfolge, auch abgelehnte. */
    public List<String> geschrieben() {
        return List.copyOf(geschrieben);
    }

    public synchronized Object gelesen(String schluessel) {
        return werte.get(schluessel);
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
    public synchronized SchreibErgebnis schreiben(String schluessel, Object wert) {
        geschrieben.add(schluessel + "=" + wert);
        if (!schluessel.startsWith("IN_")) return SchreibErgebnis.abgelehnt(schluessel, "nur IN_*");
        if (zustand != SpsZustand.VERBUNDEN) return SchreibErgebnis.abgelehnt(schluessel, "nicht verbunden");
        if (schreibfehler.contains(schluessel)) return SchreibErgebnis.fehler(schluessel, "Testfehler");
        wert(schluessel, wert);
        String rueck = rueckmeldungen.get(schluessel);
        if (rueck != null) {
            if (rueckmeldungAktiv) wert(rueck, wert);
        } else if (quittiert && Boolean.TRUE.equals(wert) && schluessel.startsWith("IN_Steuerung.")) {
            wert(schluessel, false);
        }
        return SchreibErgebnis.ok(schluessel);
    }

    @Override
    public void close() {
    }
}
