package de.jf.karlsruhe.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.jf.karlsruhe.export.PeerClient.PeerData;
import de.jf.karlsruhe.model.dto.ExportAgeGroupRefDTO;
import de.jf.karlsruhe.model.dto.ExportTournamentDTO;
import de.jf.karlsruhe.service.ExportService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Schreibt die Turnierdaten regelmäßig als JSON-Dateien auf die Website. Laufen mehrere Instanzen, lädt nur
 * eine hoch und holt sich die Altersgruppen der anderen über {@code export.peer-urls}.
 */
@Service
public class WebsiteExportService {

    private static final Logger log = LoggerFactory.getLogger(WebsiteExportService.class);

    private final ExportService exportService;
    private final PeerClient peerClient;
    private final ObjectMapper objectMapper;
    private final ExportProperties properties;
    private final ExportTarget target;

    /** Letzter bekannter Stand je Instanz, damit ihre Gruppen bei einem Ausfall auf der Website bleiben. */
    private final Map<String, PeerData> lastPeerData = new HashMap<>();

    private volatile boolean enabled = true;
    private volatile LocalDateTime lastSuccess;
    private volatile String lastError;
    private volatile List<String> warnings = List.of();
    private volatile List<String> files = List.of();

    public WebsiteExportService(ExportService exportService, PeerClient peerClient, ObjectMapper objectMapper, ExportProperties properties) {
        this.exportService = exportService;
        this.peerClient = peerClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.target = createTarget(properties);
    }

    private static ExportTarget createTarget(ExportProperties properties) {
        if (!properties.ftp().host().isBlank()) return new FtpExportTarget(properties.ftp());
        if (!properties.directory().isBlank()) return new DirectoryExportTarget(Path.of(properties.directory()));
        return null;
    }

    @Scheduled(fixedDelayString = "${export.interval-seconds}", initialDelayString = "${export.interval-seconds}", timeUnit = TimeUnit.SECONDS)
    void scheduledUpload() {
        if (enabled && target != null) upload();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** Lädt den aktuellen Stand hoch. Fehler landen im Status, damit der nächste Versuch normal weiterläuft. */
    public synchronized ExportStatus upload() {
        if (target == null) {
            throw new IllegalStateException("Es ist kein Ziel für den Website-Export eingerichtet.");
        }
        List<String> currentWarnings = new ArrayList<>();
        try {
            Map<String, byte[]> content = collectFiles(currentWarnings);
            if (content.isEmpty()) {
                lastError = "Es gibt noch kein Turnier zum Hochladen.";
            } else {
                target.write(content);
                files = List.copyOf(content.keySet());
                lastSuccess = LocalDateTime.now();
                lastError = null;
            }
        } catch (IOException | RuntimeException e) {
            log.error("Website-Export fehlgeschlagen", e);
            lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        }
        warnings = List.copyOf(currentWarnings);
        return status();
    }

    public ExportStatus status() {
        return new ExportStatus(enabled, target == null ? null : target.description(), properties.intervalSeconds(),
                properties.peerUrls(), lastSuccess, lastError, warnings, files);
    }

    private Map<String, byte[]> collectFiles(List<String> currentWarnings) throws IOException {
        ExportTournamentDTO tournament = exportService.exportTournament();
        if (tournament == null) return Map.of();

        List<JsonNode> references = new ArrayList<>();
        Map<String, JsonNode> ageGroups = new LinkedHashMap<>();
        for (ExportAgeGroupRefDTO reference : tournament.getAgeGroups()) {
            references.add(objectMapper.valueToTree(reference));
            ageGroups.put(reference.getId(), objectMapper.valueToTree(exportService.exportAgeGroup(reference.getId())));
        }
        for (String peerUrl : properties.peerUrls()) {
            fetchPeer(peerUrl, currentWarnings).ageGroups().forEach((reference, data) -> {
                String id = reference.path("id").asText();
                if (!id.matches("[a-z0-9-]+")) {
                    currentWarnings.add("Ungültige Altersgruppe von " + peerUrl + " wurde ausgelassen.");
                } else if (ageGroups.putIfAbsent(id, data) == null) {
                    references.add(reference);
                } else {
                    currentWarnings.add("Die Altersgruppe " + reference.path("label").asText()
                            + " gibt es mehrfach. Die Daten von " + peerUrl + " wurden ausgelassen.");
                }
            });
        }

        Map<String, Object> merged = new LinkedHashMap<>();
        merged.put("tournamentName", tournament.getTournamentName());
        merged.put("lastUpdated", tournament.getLastUpdated());
        merged.put("ageGroups", references);

        // Verzeichnis zuletzt, damit es nie auf noch fehlende Dateien verweist
        Map<String, byte[]> content = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> ageGroup : ageGroups.entrySet()) {
            content.put(ageGroup.getKey() + ".json", objectMapper.writeValueAsBytes(ageGroup.getValue()));
        }
        content.put("tournament.json", objectMapper.writeValueAsBytes(merged));
        return content;
    }

    private PeerData fetchPeer(String peerUrl, List<String> currentWarnings) {
        try {
            PeerData data = peerClient.fetch(peerUrl);
            lastPeerData.put(peerUrl, data);
            return data;
        } catch (RuntimeException e) {
            log.warn("Instanz {} ist nicht erreichbar: {}", peerUrl, e.getMessage());
            PeerData known = lastPeerData.get(peerUrl);
            currentWarnings.add("Die Instanz " + peerUrl + " ist nicht erreichbar. "
                    + (known != null ? "Ihr letzter Stand wurde verwendet." : "Ihre Altersgruppen fehlen."));
            return known != null ? known : new PeerData(Map.of());
        }
    }
}
