package de.jf.karlsruhe.export;

import java.io.IOException;
import java.nio.file.*;
import java.util.Map;

/** Schreibt in ein lokales Verzeichnis, zum Beispiel wenn der Live-Ticker auf demselben Rechner läuft. */
public record DirectoryExportTarget(Path directory) implements ExportTarget {

    @Override
    public void write(Map<String, byte[]> files) throws IOException {
        Files.createDirectories(directory);
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            // Erst vollständig schreiben, dann umbenennen, damit niemand eine halbe Datei liest
            Path temporary = directory.resolve(file.getKey() + ".tmp");
            Files.write(temporary, file.getValue());
            Files.move(temporary, directory.resolve(file.getKey()), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Override
    public String description() {
        return "Verzeichnis " + directory;
    }
}
