package de.jf.karlsruhe.export;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Zustand des Website-Exports für die Oberfläche.
 *
 * @param target      Ziel der Dateien oder {@code null}, wenn keines eingerichtet ist
 * @param lastSuccess Letzter erfolgreicher Upload
 * @param lastError   Fehler des letzten Versuchs, {@code null} wenn er geklappt hat
 * @param warnings    Hinweise des letzten Versuchs, zum Beispiel nicht erreichbare Instanzen
 * @param files       Zuletzt hochgeladene Dateien
 */
public record ExportStatus(
        boolean enabled,
        String target,
        int intervalSeconds,
        List<String> peerUrls,
        LocalDateTime lastSuccess,
        String lastError,
        List<String> warnings,
        List<String> files
) {}
