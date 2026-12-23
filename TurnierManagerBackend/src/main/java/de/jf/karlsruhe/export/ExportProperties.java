package de.jf.karlsruhe.export;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/** Einstellungen des Website-Exports, siehe application.properties. */
@ConfigurationProperties("export")
public record ExportProperties(int intervalSeconds, List<String> peerUrls, String directory, Ftp ftp) {

    public record Ftp(String host, int port, String user, String password, String path, boolean tls) {
        /** Ohne Passwort, damit es nicht versehentlich im Log landet. */
        @Override
        public String toString() {
            return "Ftp[host=" + host + ", port=" + port + ", user=" + user + ", path=" + path + ", tls=" + tls + "]";
        }
    }
}
