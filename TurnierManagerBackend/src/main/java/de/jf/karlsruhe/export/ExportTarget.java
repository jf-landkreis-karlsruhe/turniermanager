package de.jf.karlsruhe.export;

import java.io.IOException;
import java.util.Map;

/** Ziel, an das die Dateien für die Website geschrieben werden. */
public interface ExportTarget {

    void write(Map<String, byte[]> files) throws IOException;

    /** Beschreibung für die Oberfläche, ohne Zugangsdaten. */
    String description();
}
