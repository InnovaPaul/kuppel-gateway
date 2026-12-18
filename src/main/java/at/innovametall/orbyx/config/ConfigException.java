package at.innovametall.orbyx.config;

import java.io.Serial;

/** Die Konfiguration fehlt, ist nicht lesbar oder enthält ungültige Werte. */
public class ConfigException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    public ConfigException(String message) {
        super(message);
    }

    public ConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}
