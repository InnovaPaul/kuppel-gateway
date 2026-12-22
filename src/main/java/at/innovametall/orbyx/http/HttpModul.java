package at.innovametall.orbyx.http;

import io.javalin.config.RoutesConfig;

/** Ein Teil der HTTP-Schnittstelle (eigene API, später Alpaca), der seine Routen am gemeinsamen Server anmeldet. */
public interface HttpModul {

    void routenAnmelden(RoutesConfig routen);

    /** Wird beim Beenden des Servers aufgerufen. */
    default void beenden() {
    }
}
