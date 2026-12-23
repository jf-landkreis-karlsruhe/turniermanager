package de.jf.karlsruhe.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import de.jf.karlsruhe.IntegrationTest;
import de.jf.karlsruhe.model.dto.StartQualificationDTO;
import de.jf.karlsruhe.service.ExportService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockftpserver.fake.FakeFtpServer;
import org.mockftpserver.fake.UserAccount;
import org.mockftpserver.fake.filesystem.DirectoryEntry;
import org.mockftpserver.fake.filesystem.FileEntry;
import org.mockftpserver.fake.filesystem.UnixFakeFileSystem;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class WebsiteExportServiceTest extends IntegrationTest {

    private static final ExportProperties.Ftp NO_FTP = new ExportProperties.Ftp("", 21, "", "", "/data", false);

    @Autowired ExportService exportService;
    @Autowired PeerClient peerClient;
    @Autowired ObjectMapper json;
    @TempDir Path directory;
    private HttpServer peer;

    @AfterEach
    void stopPeer() {
        if (peer != null) peer.stop(0);
    }

    @Test
    void writesTournamentAndAgeGroups() throws Exception {
        plan("U13");

        ExportStatus status = toDirectory(List.of()).upload();

        assertThat(status.lastError()).isNull();
        assertThat(status.files()).containsExactly("u13.json", "tournament.json");
        assertThat(read("tournament.json").at("/ageGroups/0/file").asText()).isEqualTo("data/u13.json");
        assertThat(read("u13.json").path("matches")).hasSize(1);
        assertThat(read("u13.json").path("tables")).hasSize(1);
        try (var written = Files.list(directory)) {
            assertThat(written).hasSize(2);
        }
    }

    @Test
    void mergesAgeGroupsOfOtherInstances() throws Exception {
        plan("U13");

        ExportStatus status = toDirectory(List.of(startPeer("kinder", "Kinder"))).upload();

        assertThat(status.warnings()).isEmpty();
        assertThat(read("tournament.json").at("/ageGroups/1/label").asText()).isEqualTo("Kinder");
        assertThat(read("kinder.json").path("ageGroup").asText()).isEqualTo("Kinder");
    }

    @Test
    void keepsLastStateOfAnUnreachableInstance() throws Exception {
        plan("U13");
        WebsiteExportService service = toDirectory(List.of(startPeer("kinder", "Kinder")));
        service.upload();
        peer.stop(0);

        ExportStatus status = service.upload();

        assertThat(status.lastError()).isNull();
        assertThat(status.warnings()).singleElement().asString().contains("nicht erreichbar", "letzter Stand");
        assertThat(read("tournament.json").path("ageGroups")).hasSize(2);
    }

    @Test
    void ownAgeGroupWinsAndDuplicateIsReported() throws Exception {
        plan("U13");

        ExportStatus status = toDirectory(List.of(startPeer("u13", "U13"))).upload();

        assertThat(status.warnings()).singleElement().asString().contains("mehrfach");
        assertThat(read("u13.json").path("matches")).hasSize(1);
    }

    @Test
    void ignoresFileNamesThatLeaveTheTarget() throws Exception {
        plan("U13");

        ExportStatus status = toDirectory(List.of(startPeer("../boese", "Fremd"))).upload();

        assertThat(status.files()).containsExactly("u13.json", "tournament.json");
        assertThat(status.warnings()).hasSize(1);
    }

    @Test
    void uploadsByFtpAndReportsWrongPassword() {
        plan("U13");
        FakeFtpServer server = new FakeFtpServer();
        server.setServerControlPort(0);
        server.addUserAccount(new UserAccount("web", "geheim", "/"));
        UnixFakeFileSystem fileSystem = new UnixFakeFileSystem();
        fileSystem.add(new DirectoryEntry("/ticker/data"));
        server.setFileSystem(fileSystem);
        server.start();
        try {
            ExportStatus success = toFtp(server.getServerControlPort(), "geheim").upload();
            assertThat(success.lastError()).isNull();
            assertThat(((FileEntry) fileSystem.getEntry("/ticker/data/tournament.json")).getSize()).isPositive();

            ExportStatus failure = toFtp(server.getServerControlPort(), "falsch").upload();
            assertThat(failure.lastError()).contains("Anmeldung fehlgeschlagen").doesNotContain("falsch");
            assertThat(failure.lastSuccess()).isNull();
        } finally {
            server.stop();
        }
    }

    @Test
    void withoutTargetTheExportIsOff() throws Exception {
        mvc.perform(get("/export/website")).andExpect(status().isOk())
                .andExpect(jsonPath("$.target").doesNotExist());
        mvc.perform(post("/export/website/upload")).andExpect(status().isConflict());
    }

    private void plan(String ageGroup) {
        createTournament();
        createAgeGroup(ageGroup, 2, 1);
        generator.startQualification(StartQualificationDTO.fullRoundRobin());
    }

    private WebsiteExportService toDirectory(List<String> peers) {
        return new WebsiteExportService(exportService, peerClient, json,
                new ExportProperties(30, peers, directory.toString(), NO_FTP));
    }

    private WebsiteExportService toFtp(int port, String password) {
        return new WebsiteExportService(exportService, peerClient, json, new ExportProperties(30, List.of(), "",
                new ExportProperties.Ftp("localhost", port, "web", password, "/ticker/data", false)));
    }

    private JsonNode read(String file) throws IOException {
        return json.readTree(directory.resolve(file).toFile());
    }

    private String startPeer(String id, String label) throws IOException {
        peer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        peer.createContext("/export/", exchange -> {
            Object body = exchange.getRequestURI().getPath().endsWith("/tournament")
                    ? Map.of("tournamentName", "Zweite Instanz", "ageGroups",
                    List.of(Map.of("id", id, "label", label, "file", "data/" + id + ".json")))
                    : Map.of("ageGroup", label, "matches", List.of());
            byte[] bytes = json.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        peer.start();
        return "http://localhost:" + peer.getAddress().getPort();
    }
}
