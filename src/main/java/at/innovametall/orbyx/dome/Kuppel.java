package at.innovametall.orbyx.dome;

import at.innovametall.orbyx.config.DomeConfig;
import at.innovametall.orbyx.config.DomeConfig.Ruecksetzen;
import at.innovametall.orbyx.config.DomeConfig.Schaltart;
import at.innovametall.orbyx.config.DomeConfig.Zwischenstellung;
import at.innovametall.orbyx.dome.BefehlErgebnis.Fehlerart;
import at.innovametall.orbyx.dome.BefehlErgebnis.Status;
import at.innovametall.orbyx.plc.SchreibErgebnis;
import at.innovametall.orbyx.plc.Sps;
import at.innovametall.orbyx.plc.SpsAbbild;
import at.innovametall.orbyx.plc.SpsBeobachter;
import at.innovametall.orbyx.plc.SpsZustand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/**
 * Die Kuppel aus Sicht von Alpaca, eigener API und Weboberfläche (Regel 6: diese sprechen nur hiermit,
 * nie direkt mit {@code plc}).
 *
 * <p>Sicherheit (Regel 1):
 * <ul>
 *   <li>Vor jedem Befehl: Nur-Lese-Modus, gültige SPS-Verbindung, dann je nach Befehl Not-Halt, Summenalarm,
 *       Sicherheitsluke, Remote, Bereit, Wetter. Unbekannte Werte zählen als "nicht in Ordnung".
 *       Abgelehnt = nichts geschrieben.</li>
 *   <li>Startbits: vorher muss das Bit 0 sein (sonst ist der vorige Befehl unquittiert). Erst Sollwerte, dann das
 *       Startbit. Quittung = die SPS setzt es zurück. Bleibt sie aus, nimmt das Gateway das Bit zurück (schreibt 0),
 *       meldet einen Fehler und wiederholt <b>nicht</b>.</li>
 *   <li>Stopp (AbortSlew) wird nie durch Freigaben verhindert und wartet nicht auf andere Befehle.</li>
 *   <li>Jeder Befehl wird gemeldet ({@link BefehlBeobachter}), auch abgelehnte.</li>
 * </ul>
 * Alles, was an der Anlage noch nicht feststeht, kommt aus {@link DomeConfig}.
 */
public final class Kuppel {

    private static final Logger LOG = LoggerFactory.getLogger(Kuppel.class);
    private static final long ABFRAGE_MS = 20;

    private enum Bewegung { DREHEN, SHUTTER_OEFFNEN, SHUTTER_SCHLIESSEN }

    private final Sps sps;
    private final DomeConfig cfg;
    private final boolean nurLesen;
    private final Map<String, List<String>> struktur;
    private final List<BefehlBeobachter> beobachter = new CopyOnWriteArrayList<>();
    /** Ein Befehl nach dem anderen (außer Stopp). */
    private final Object befehlsSperre = new Object();

    /** Zuletzt bekannte Fahrrichtung des Shutters (aus Befehl oder Positionsänderung). */
    private volatile ShutterStatus shutterRichtung;
    private volatile Long letzteShutterPosition;

    /*
     * Befohlene, aber von der SPS noch nicht gemeldete Bewegung (System.nanoTime() bis wann, 0 = keine).
     * Alpaca verlangt Slewing bzw. Opening/Closing sofort nach dem Befehl; die SPS meldet die Bewegung erst etwas
     * später. Gilt nur, solange das Ziel nicht erreicht ist, höchstens dome.befehle.bewegungsstartMs.
     */
    private volatile long drehenAnstehendBis;
    private volatile double drehZiel;
    private volatile long shutterAnstehendBis;

    /**
     * @param sps      Zugriff auf die SPS
     * @param cfg      Verhalten (Abschnitt {@code dome})
     * @param nurLesen Nur-Lese-Modus ({@code plc.readOnly}) – jeder Befehl wird abgelehnt
     * @param struktur Strukturen und Variablen in Anzeigereihenfolge ({@code plc.nodes}), für die Diagnose
     */
    public Kuppel(Sps sps, DomeConfig cfg, boolean nurLesen, Map<String, ? extends Map<String, ?>> struktur) {
        this.sps = Objects.requireNonNull(sps);
        this.cfg = Objects.requireNonNull(cfg);
        this.nurLesen = nurLesen;
        Map<String, List<String>> s = new LinkedHashMap<>();
        struktur.forEach((name, vars) -> s.put(name, List.copyOf(vars.keySet())));
        this.struktur = Collections.unmodifiableMap(s);
        sps.beobachten(new SpsBeobachter() {
            @Override
            public void wertGeaendert(String schluessel, Object wert) {
                if (Db.IST_POS_SHUTTER.equals(schluessel)) shutterTrend(wert);
                // Bewegung von der SPS gemeldet: die "anstehende" Bewegung ist damit erledigt
                if (Db.DREHEN_BEWEGUNG.equals(schluessel) && Boolean.TRUE.equals(wert)) drehenAnstehendBis = 0;
                if (Db.SHUTTER_BEWEGUNG.equals(schluessel) && Boolean.TRUE.equals(wert)) shutterAnstehendBis = 0;
            }

            @Override
            public void zustandGeaendert(SpsZustand alt, SpsZustand neu) {
                if (neu != SpsZustand.VERBUNDEN) letzteShutterPosition = null;
            }
        });
    }

    public void befehleBeobachten(BefehlBeobachter b) {
        beobachter.add(Objects.requireNonNull(b));
    }

    /** Benachrichtigt bei jeder Änderung von Wert oder Verbindungszustand. Schnell zurückkehren! */
    public void beiAenderung(Runnable aktion) {
        Objects.requireNonNull(aktion);
        sps.beobachten(new SpsBeobachter() {
            @Override
            public void zustandGeaendert(SpsZustand alt, SpsZustand neu) {
                aktion.run();
            }

            @Override
            public void wertGeaendert(String schluessel, Object wert) {
                aktion.run();
            }
        });
    }

    public boolean nurLesen() {
        return nurLesen;
    }

    /** Darf das Gateway Remote-Betrieb anwählen ({@code dome.freigaben.remoteAnwaehlenErlaubt})? */
    public boolean remoteAnwaehlenErlaubt() {
        return cfg.freigaben().remoteAnwaehlenErlaubt();
    }

    // ==== Status ======================================================================================

    public KuppelStatus status() {
        SpsAbbild a = sps.abbild();
        boolean gueltig = a.gueltig();
        Double azimut = grad(a, Db.IST_POS_DREHEN);
        if (azimut != null) azimut = normieren(azimut);
        Double sollAzimut = grad(a, Db.SOLL_POS_DREHEN);
        Boolean drehenBew = a.bool(Db.DREHEN_BEWEGUNG).orElse(null);
        Double shutter = grad(a, Db.IST_POS_SHUTTER);
        Boolean shutterBew = a.bool(Db.SHUTTER_BEWEGUNG).orElse(null);
        Boolean referenziert = a.bool(Db.REFERENZIERT).orElse(null);
        Boolean summenalarm = a.bool(Db.SUMMENALARM).orElse(null);

        long jetzt = System.nanoTime();
        // Eine befohlene Bewegung kann nur anlaufen, wenn kein Not-Halt und kein Alarm ansteht
        boolean kannAnlaufen = gueltig && Boolean.TRUE.equals(a.bool(Db.NOT_HALT).orElse(null))
                && Boolean.FALSE.equals(summenalarm);
        boolean drehenAnstehend = kannAnlaufen && jetzt < drehenAnstehendBis && !Boolean.TRUE.equals(drehenBew)
                && azimut != null && winkelAbstand(azimut, drehZiel) > cfg.drehen().toleranzGrad();
        boolean shutterAnstehend = kannAnlaufen && jetzt < shutterAnstehendBis && !Boolean.TRUE.equals(shutterBew)
                && shutter != null && Math.abs(shutter - shutterZiel()) > cfg.shutter().toleranzGrad();

        boolean slewing = Boolean.TRUE.equals(drehenBew) || Boolean.TRUE.equals(shutterBew)
                || drehenAnstehend || shutterAnstehend;
        boolean atHome = gueltig && Boolean.TRUE.equals(referenziert) && Boolean.FALSE.equals(drehenBew)
                && !drehenAnstehend
                && azimut != null && winkelAbstand(azimut, cfg.drehen().homeAzimutGrad()) <= cfg.drehen().toleranzGrad();

        Map<Geraet, Boolean> geraete = new EnumMap<>(Geraet.class);
        for (Geraet g : Geraet.values()) geraete.put(g, a.bool(g.rueckmeldung()).orElse(null));

        return new KuppelStatus(gueltig, a.zustand().name(),
                azimut, sollAzimut, drehenBew,
                shutter, shutterBew, shutterStatus(gueltig, shutter,
                        Boolean.TRUE.equals(shutterBew) || shutterAnstehend ? Boolean.TRUE : shutterBew, summenalarm),
                slewing, referenziert, atHome,
                a.bool(Db.BEREIT).orElse(null), a.bool(Db.REMOTE_AKTIV).orElse(null), a.bool(Db.LOCAL_AKTIV).orElse(null),
                nicht(a.bool(Db.NOT_HALT).orElse(null)), nicht(a.bool(Db.SICHERHEITSLUKE).orElse(null)),
                a.bool(Db.WETTERSTATION).orElse(null), summenalarm, a.bool(Db.SUMMENWARNUNG).orElse(null),
                ganzzahl(a, Db.ALARMWORD), ganzzahl(a, Db.WARNWORD),
                Collections.unmodifiableMap(geraete),
                skaliert(a, Db.TEMPERATUR_OBEN, 10), skaliert(a, Db.TEMPERATUR_UNTEN, 10),
                skaliert(a, Db.FEUCHTE_OBEN, 10), skaliert(a, Db.FEUCHTE_UNTEN, 10),
                a.zeit());
    }

    private ShutterStatus shutterStatus(boolean gueltig, Double pos, Boolean bewegung, Boolean summenalarm) {
        DomeConfig.Shutter s = cfg.shutter();
        if (!gueltig || pos == null || bewegung == null) return ShutterStatus.FEHLER;
        if (s.fehlerBeiSummenalarm() && !Boolean.FALSE.equals(summenalarm)) return ShutterStatus.FEHLER;
        if (bewegung) {
            ShutterStatus r = shutterRichtung;
            return r == null ? ShutterStatus.FEHLER : r;
        }
        if (Math.abs(pos - s.offenGrad()) <= s.toleranzGrad()) return ShutterStatus.OFFEN;
        if (Math.abs(pos - s.zuGrad()) <= s.toleranzGrad()) return ShutterStatus.ZU;
        return s.zwischenstellung() == Zwischenstellung.OFFEN ? ShutterStatus.OFFEN : ShutterStatus.FEHLER;
    }

    /** Zielwinkel der zuletzt befohlenen Shutter-Fahrt. */
    private double shutterZiel() {
        return shutterRichtung == ShutterStatus.SCHLIESST ? cfg.shutter().zuGrad() : cfg.shutter().offenGrad();
    }

    private long anstehendBis() {
        return System.nanoTime() + cfg.befehle().bewegungsstartMs() * 1_000_000L;
    }

    private void shutterTrend(Object wert) {
        if (!(wert instanceof Number n)) return;
        long neu = n.longValue();
        Long alt = letzteShutterPosition;
        letzteShutterPosition = neu;
        if (alt == null || alt == neu) return;
        // "öffnet" = Richtung von zu nach offen (unabhängig davon, ob offenGrad größer oder kleiner ist)
        boolean richtungOffen = (neu - alt > 0) == (cfg.shutter().offenGrad() > cfg.shutter().zuGrad());
        shutterRichtung = richtungOffen ? ShutterStatus.OEFFNET : ShutterStatus.SCHLIESST;
    }

    /** Diagnose: Verbindungszustand und alle Rohwerte (Boolean/Long, unbekannt = null). */
    public KuppelDiagnose diagnose() {
        SpsAbbild abbild = sps.abbild();
        Map<String, Map<String, Object>> werte = new LinkedHashMap<>();
        struktur.forEach((name, vars) -> {
            Map<String, Object> v = new LinkedHashMap<>();
            for (String var : vars) {
                String schluessel = name + "." + var;
                Object wert = abbild.bool(schluessel).<Object>map(b -> b)
                        .or(() -> abbild.zahl(schluessel).map(z -> z))
                        .orElse(null);
                v.put(var, wert);
            }
            werte.put(name, Collections.unmodifiableMap(v));
        });
        return new KuppelDiagnose(abbild.zustand().name(), abbild.gueltig(), abbild.zeit(),
                Collections.unmodifiableMap(werte));
    }

    // ==== Befehle =====================================================================================

    /** Auf Azimut fahren (0 ≤ azimut < 360). */
    public BefehlErgebnis slewToAzimuth(double azimut, Auftraggeber von) {
        Map<String, Object> p = Map.of("azimuth", azimut);
        synchronized (befehlsSperre) {
            BefehlErgebnis abgelehnt = verbindungPruefen(Befehl.SLEW_TO_AZIMUTH, von, p);
            if (abgelehnt == null && (!Double.isFinite(azimut) || azimut < 0 || azimut >= 360)) {
                abgelehnt = ablehnen(Befehl.SLEW_TO_AZIMUTH, von, p, Fehlerart.UNGUELTIGER_WERT,
                        "Azimut muss zwischen 0 und 360° liegen (360 ausgeschlossen): " + azimut);
            }
            if (abgelehnt == null) abgelehnt = freigabePruefen(Befehl.SLEW_TO_AZIMUTH, von, p, Bewegung.DREHEN);
            if (abgelehnt != null) return melden(abgelehnt);

            Map<String, Object> vorab = new LinkedHashMap<>();
            double v = cfg.drehen().geschwindigkeitGradProS();
            if (v > 0) vorab.put(Db.SOLL_V_DREHEN, (int) Math.round(v * 100));
            long sollwert = Math.round(azimut * 100) % 36000; // 359,996° -> 0°
            vorab.put(Db.SOLL_POS_DREHEN, sollwert);
            anstehendMarkieren(Bewegung.DREHEN, sollwert / 100.0);
            return melden(anstehendPruefen(Bewegung.DREHEN,
                    startbitBefehl(Befehl.SLEW_TO_AZIMUTH, von, p, vorab, Db.START_DREHEN)));
        }
    }

    /** Referenzfahrt (Alpaca FindHome). */
    public BefehlErgebnis findHome(Auftraggeber von) {
        return bewegungsBefehl(Befehl.FIND_HOME, von, Bewegung.DREHEN, Db.REFERENZIEREN);
    }

    public BefehlErgebnis openShutter(Auftraggeber von) {
        return bewegungsBefehl(Befehl.OPEN_SHUTTER, von, Bewegung.SHUTTER_OEFFNEN, Db.SHUTTER_OPEN);
    }

    public BefehlErgebnis closeShutter(Auftraggeber von) {
        return bewegungsBefehl(Befehl.CLOSE_SHUTTER, von, Bewegung.SHUTTER_SCHLIESSEN, Db.SHUTTER_CLOSE);
    }

    /**
     * Alles anhalten (Drehen und Shutter). Wird nie durch Freigaben (Alarm, Local ...) verhindert, nur durch
     * Nur-Lese-Modus und fehlende Verbindung, und wartet nicht auf laufende Befehle.
     */
    public BefehlErgebnis abortSlew(Auftraggeber von) {
        Map<String, Object> p = Map.of();
        BefehlErgebnis abgelehnt = verbindungPruefen(Befehl.ABORT_SLEW, von, p);
        if (abgelehnt != null) return melden(abgelehnt);
        drehenAnstehendBis = 0;
        shutterAnstehendBis = 0;
        Map<String, Object> geschrieben = new LinkedHashMap<>();
        // Beide Stopps immer versuchen, auch wenn der erste scheitert
        String f1 = ausloesen(Db.STOPP_DREHEN, geschrieben, false);
        String f2 = ausloesen(Db.STOPP_SHUTTER, geschrieben, false);
        if (f1 == null && f2 == null) return melden(ausgefuehrt(Befehl.ABORT_SLEW, von, p, geschrieben, "angehalten"));
        String grund = String.join("; ", f1 == null ? "Drehen angehalten" : "Drehen: " + f1,
                f2 == null ? "Shutter angehalten" : "Shutter: " + f2);
        return melden(ergebnis(Befehl.ABORT_SLEW, von, p, Status.FEHLER, Fehlerart.SPS_FEHLER, grund, geschrieben));
    }

    /** Alarme quittieren (die SPS nimmt ihn nur an, wenn die Ursache weg ist). */
    public BefehlErgebnis reset(Auftraggeber von) {
        return einfacherBefehl(Befehl.RESET, von, Db.RESET, null);
    }

    public BefehlErgebnis localAnwaehlen(Auftraggeber von) {
        return einfacherBefehl(Befehl.LOCAL_ANWAEHLEN, von, Db.LOCAL_ANWAEHLEN, null);
    }

    public BefehlErgebnis remoteAnwaehlen(Auftraggeber von) {
        return einfacherBefehl(Befehl.REMOTE_ANWAEHLEN, von, Db.REMOTE_ANWAEHLEN,
                cfg.freigaben().remoteAnwaehlenErlaubt() ? null
                        : "Remote-Betrieb anwählen ist gesperrt (dome.freigaben.remoteAnwaehlenErlaubt)");
    }

    /** Licht, Lüfter oder Heizung ein- bzw. ausschalten; erfolgreich erst mit passender Rückmeldung. */
    public BefehlErgebnis schalten(Geraet geraet, boolean an, Auftraggeber von) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("geraet", geraet.name());
        p.put("ein", an);
        synchronized (befehlsSperre) {
            BefehlErgebnis abgelehnt = verbindungPruefen(Befehl.GERAET_SCHALTEN, von, p);
            if (abgelehnt == null && cfg.freigaben().geraeteNurRemote()
                    && !Boolean.TRUE.equals(sps.abbild().bool(Db.REMOTE_AKTIV).orElse(null))) {
                abgelehnt = ablehnen(Befehl.GERAET_SCHALTEN, von, p, Fehlerart.UNGUELTIGE_OPERATION,
                        "Remote-Betrieb nicht aktiv");
            }
            if (abgelehnt != null) return melden(abgelehnt);

            Map<String, Object> geschrieben = new LinkedHashMap<>();
            if (cfg.geraete().schaltart() == Schaltart.ZUSTAND) {
                SchreibErgebnis r = sps.schreiben(geraet.befehl(), an);
                if (!r.ok()) {
                    return melden(ergebnis(Befehl.GERAET_SCHALTEN, von, p, Status.FEHLER, Fehlerart.SPS_FEHLER,
                            "Schreiben fehlgeschlagen: " + r.grund(), geschrieben));
                }
                geschrieben.put(geraet.befehl(), an);
            } else {
                Boolean ist = sps.abbild().bool(geraet.rueckmeldung()).orElse(null);
                if (Boolean.valueOf(an).equals(ist)) {
                    return melden(ausgefuehrt(Befehl.GERAET_SCHALTEN, von, p, geschrieben,
                            geraet.bezeichnung() + " ist bereits " + (an ? "an" : "aus")));
                }
                String fehler = ausloesen(geraet.befehl(), geschrieben, true);
                if (fehler != null) {
                    return melden(ergebnis(Befehl.GERAET_SCHALTEN, von, p, Status.FEHLER, Fehlerart.SPS_FEHLER,
                            fehler, geschrieben));
                }
            }
            boolean rueckmeldung = warten(a -> Boolean.valueOf(an).equals(a.bool(geraet.rueckmeldung()).orElse(null)));
            if (!rueckmeldung) {
                return melden(ergebnis(Befehl.GERAET_SCHALTEN, von, p, Status.FEHLER, Fehlerart.SPS_FEHLER,
                        "Keine Rückmeldung \"" + (an ? "an" : "aus") + "\" von " + geraet.bezeichnung()
                                + " innerhalb " + cfg.befehle().quittungTimeoutMs() + " ms", geschrieben));
            }
            return melden(ausgefuehrt(Befehl.GERAET_SCHALTEN, von, p, geschrieben,
                    geraet.bezeichnung() + " " + (an ? "an" : "aus")));
        }
    }

    // ==== Ablauf ======================================================================================

    private BefehlErgebnis bewegungsBefehl(Befehl befehl, Auftraggeber von, Bewegung art, String startbit) {
        Map<String, Object> p = Map.of();
        synchronized (befehlsSperre) {
            BefehlErgebnis abgelehnt = verbindungPruefen(befehl, von, p);
            if (abgelehnt == null) abgelehnt = freigabePruefen(befehl, von, p, art);
            if (abgelehnt != null) return melden(abgelehnt);
            anstehendMarkieren(art, cfg.drehen().homeAzimutGrad());
            return melden(anstehendPruefen(art, startbitBefehl(befehl, von, p, Map.of(), startbit)));
        }
    }

    /** Bewegung als "befohlen, läuft gleich an" merken (vor dem Startbit, damit die SPS-Meldung nicht dazwischenkommt). */
    private void anstehendMarkieren(Bewegung art, double drehziel) {
        switch (art) {
            case DREHEN -> {
                drehZiel = drehziel;
                drehenAnstehendBis = anstehendBis();
            }
            case SHUTTER_OEFFNEN, SHUTTER_SCHLIESSEN -> {
                shutterRichtung = art == Bewegung.SHUTTER_OEFFNEN ? ShutterStatus.OEFFNET : ShutterStatus.SCHLIESST;
                shutterAnstehendBis = anstehendBis();
            }
        }
    }

    /** Ist der Befehl gescheitert, läuft auch nichts an. */
    private BefehlErgebnis anstehendPruefen(Bewegung art, BefehlErgebnis e) {
        if (!e.ok()) {
            if (art == Bewegung.DREHEN) drehenAnstehendBis = 0;
            else shutterAnstehendBis = 0;
        }
        return e;
    }

    /** Befehl ohne Bewegung (Reset, Local/Remote): nur Nur-Lese-Modus, Verbindung und ggf. eine Sperre. */
    private BefehlErgebnis einfacherBefehl(Befehl befehl, Auftraggeber von, String startbit, String gesperrt) {
        Map<String, Object> p = Map.of();
        synchronized (befehlsSperre) {
            BefehlErgebnis abgelehnt = verbindungPruefen(befehl, von, p);
            if (abgelehnt == null && gesperrt != null) {
                abgelehnt = ablehnen(befehl, von, p, Fehlerart.UNGUELTIGE_OPERATION, gesperrt);
            }
            if (abgelehnt != null) return melden(abgelehnt);
            return melden(startbitBefehl(befehl, von, p, Map.of(), startbit));
        }
    }

    /** Sollwerte der Reihe nach schreiben, dann das Startbit auslösen. */
    private BefehlErgebnis startbitBefehl(Befehl befehl, Auftraggeber von, Map<String, Object> p,
                                          Map<String, Object> vorab, String startbit) {
        Map<String, Object> geschrieben = new LinkedHashMap<>();
        Boolean steht = sps.abbild().bool(startbit).orElse(null);
        if (steht == null) {
            return ergebnis(befehl, von, p, Status.ABGELEHNT, Fehlerart.NICHT_VERBUNDEN,
                    "Zustand von " + startbit + " unbekannt", geschrieben);
        }
        if (steht) {
            return ergebnis(befehl, von, p, Status.ABGELEHNT, Fehlerart.UNGUELTIGE_OPERATION,
                    "Voriger Befehl noch nicht quittiert (" + startbit + " steht auf 1)", geschrieben);
        }
        for (Map.Entry<String, Object> e : vorab.entrySet()) {
            SchreibErgebnis r = sps.schreiben(e.getKey(), e.getValue());
            if (!r.ok()) {
                return ergebnis(befehl, von, p, Status.FEHLER, Fehlerart.SPS_FEHLER,
                        "Schreiben von " + e.getKey() + " fehlgeschlagen: " + r.grund(), geschrieben);
            }
            geschrieben.put(e.getKey(), e.getValue());
        }
        String fehler = ausloesen(startbit, geschrieben, true);
        if (fehler != null) {
            return ergebnis(befehl, von, p, Status.FEHLER, Fehlerart.SPS_FEHLER, fehler, geschrieben);
        }
        return ausgefuehrt(befehl, von, p, geschrieben,
                cfg.befehle().startbitRuecksetzen() == Ruecksetzen.SPS ? "von der SPS quittiert" : "Impuls gesendet");
    }

    /**
     * Startbit setzen und je nach Handshake auf die Quittung warten bzw. selbst zurücksetzen.
     *
     * @param pruefen bei {@code true} muss das Bit vorher 0 sein (bei Stopp nicht: dort wird es trotzdem versucht)
     * @return {@code null} bei Erfolg, sonst der Fehlergrund
     */
    private String ausloesen(String bit, Map<String, Object> geschrieben, boolean pruefen) {
        if (pruefen && Boolean.TRUE.equals(sps.abbild().bool(bit).orElse(null))) {
            return "Voriger Befehl noch nicht quittiert (" + bit + " steht auf 1)";
        }
        SchreibErgebnis r = sps.schreiben(bit, true);
        if (!r.ok()) return "Schreiben von " + bit + " fehlgeschlagen: " + r.grund();
        geschrieben.put(bit, true);

        if (cfg.befehle().startbitRuecksetzen() == Ruecksetzen.GATEWAY) {
            schlafen(cfg.befehle().impulsMs());
            SchreibErgebnis z = sps.schreiben(bit, false);
            geschrieben.put(bit, false);
            return z.ok() ? null : "Impuls: " + bit + " konnte nicht zurückgesetzt werden: " + z.grund();
        }

        if (warten(a -> Boolean.FALSE.equals(a.bool(bit).orElse(null)))) return null;

        // Keine Quittung: Befehl zurücknehmen, damit er nicht später unerwartet ausgeführt wird. Nicht wiederholen.
        String grund = "Keine Quittung der SPS innerhalb " + cfg.befehle().quittungTimeoutMs()
                + " ms (Befehl abgelehnt oder SPS nicht erreichbar)";
        if (sps.zustand() == SpsZustand.VERBUNDEN) {
            SchreibErgebnis z = sps.schreiben(bit, false);
            if (z.ok()) {
                geschrieben.put(bit, false);
                return grund + "; Befehl zurückgenommen";
            }
            return grund + "; Zurücknehmen fehlgeschlagen: " + z.grund();
        }
        return grund + "; SPS-Verbindung verloren";
    }

    /** Wartet bis die Bedingung gilt; {@code false} bei Zeitüberschreitung oder Verbindungsverlust. */
    private boolean warten(Predicate<SpsAbbild> bedingung) {
        long ende = System.nanoTime() + cfg.befehle().quittungTimeoutMs() * 1_000_000L;
        while (true) {
            SpsAbbild a = sps.abbild();
            if (bedingung.test(a)) return true;
            if (!a.gueltig() || System.nanoTime() >= ende || Thread.currentThread().isInterrupted()) return false;
            schlafen(ABFRAGE_MS);
        }
    }

    // ==== Prüfungen ===================================================================================

    private BefehlErgebnis verbindungPruefen(Befehl befehl, Auftraggeber von, Map<String, Object> p) {
        if (nurLesen) {
            return ablehnen(befehl, von, p, Fehlerart.UNGUELTIGE_OPERATION,
                    "Nur-Lese-Modus: Schreiben an die SPS ist gesperrt (plc.readOnly)");
        }
        SpsAbbild a = sps.abbild();
        if (!a.gueltig()) {
            return ablehnen(befehl, von, p, Fehlerart.NICHT_VERBUNDEN,
                    "Keine gültige Verbindung zur SPS (" + a.zustand() + ")");
        }
        return null;
    }

    private BefehlErgebnis freigabePruefen(Befehl befehl, Auftraggeber von, Map<String, Object> p, Bewegung art) {
        SpsAbbild a = sps.abbild();
        DomeConfig.Freigaben f = cfg.freigaben();
        String grund = null;
        if (!Boolean.TRUE.equals(a.bool(Db.NOT_HALT).orElse(null))) {
            grund = "Not-Halt ausgelöst";
        } else if (!Boolean.FALSE.equals(a.bool(Db.SUMMENALARM).orElse(null))) {
            grund = "Summenalarm steht an – Ursache beheben, dann Reset";
        } else if (!Boolean.TRUE.equals(a.bool(Db.SICHERHEITSLUKE).orElse(null))
                && !(art == Bewegung.DREHEN ? f.drehenBeiOffenerLuke() : f.shutterBeiOffenerLuke())) {
            grund = "Sicherheitsluke offen";
        } else if (f.bewegungNurRemote() && !Boolean.TRUE.equals(a.bool(Db.REMOTE_AKTIV).orElse(null))) {
            grund = "Remote-Betrieb nicht aktiv";
        } else if (f.bewegungNurWennBereit() && !Boolean.TRUE.equals(a.bool(Db.BEREIT).orElse(null))) {
            grund = "SPS meldet nicht bereit";
        } else if (art == Bewegung.SHUTTER_OEFFNEN && f.shutterOeffnenNurBeiWetterOk()
                && !Boolean.TRUE.equals(a.bool(Db.WETTERSTATION).orElse(null))) {
            grund = "Wetterstation meldet nicht OK – Öffnen gesperrt";
        }
        return grund == null ? null : ablehnen(befehl, von, p, Fehlerart.UNGUELTIGE_OPERATION, grund);
    }

    // ==== Ergebnisse ==================================================================================

    private static BefehlErgebnis ablehnen(Befehl b, Auftraggeber von, Map<String, Object> p, Fehlerart art,
                                           String grund) {
        return ergebnis(b, von, p, Status.ABGELEHNT, art, grund, Map.of());
    }

    private static BefehlErgebnis ausgefuehrt(Befehl b, Auftraggeber von, Map<String, Object> p,
                                              Map<String, Object> geschrieben, String grund) {
        return ergebnis(b, von, p, Status.AUSGEFUEHRT, Fehlerart.KEINE, grund, geschrieben);
    }

    private static BefehlErgebnis ergebnis(Befehl b, Auftraggeber von, Map<String, Object> p, Status status,
                                           Fehlerart art, String grund, Map<String, Object> geschrieben) {
        return new BefehlErgebnis(b, von, p, status, art, grund, geschrieben, Instant.now());
    }

    private BefehlErgebnis melden(BefehlErgebnis e) {
        String text = "Befehl {} von {}{} {}: {} – {}";
        Object[] args = {e.befehl().bezeichnung(), e.auftraggeber().quelle(),
                e.auftraggeber().client().isEmpty() ? "" : "/" + e.auftraggeber().client(),
                e.parameter().isEmpty() ? "" : e.parameter(), e.status(), e.grund()};
        if (e.ok()) LOG.info(text, args);
        else LOG.warn(text, args);
        for (BefehlBeobachter b : beobachter) {
            try {
                b.befehl(e);
            } catch (RuntimeException ex) {
                LOG.warn("Befehls-Beobachter fehlgeschlagen: {}", ex.toString());
            }
        }
        return e;
    }

    // ==== Hilfen ======================================================================================

    private static Double grad(SpsAbbild a, String schluessel) {
        return skaliert(a, schluessel, 100);
    }

    private static Double skaliert(SpsAbbild a, String schluessel, double faktor) {
        return a.zahl(schluessel).map(z -> z / faktor).orElse(null);
    }

    private static Integer ganzzahl(SpsAbbild a, String schluessel) {
        return a.zahl(schluessel).map(Long::intValue).orElse(null);
    }

    private static Boolean nicht(Boolean b) {
        return b == null ? null : !b;
    }

    static double normieren(double grad) {
        double g = grad % 360.0;
        return g < 0 ? g + 360.0 : g;
    }

    static double winkelAbstand(double a, double b) {
        double d = Math.abs(normieren(a) - normieren(b));
        return Math.min(d, 360.0 - d);
    }

    private static void schlafen(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
