package de.jf.karlsruhe.export;

import org.apache.commons.net.ftp.FTP;
import org.apache.commons.net.ftp.FTPClient;
import org.apache.commons.net.ftp.FTPReply;
import org.apache.commons.net.ftp.FTPSClient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;

/** Lädt die Dateien per FTP oder FTPS auf den Webserver. */
public record FtpExportTarget(ExportProperties.Ftp settings) implements ExportTarget {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @Override
    public void write(Map<String, byte[]> files) throws IOException {
        FTPClient client = settings.tls() ? new FTPSClient() : new FTPClient();
        client.setConnectTimeout((int) TIMEOUT.toMillis());
        client.setDefaultTimeout((int) TIMEOUT.toMillis());
        client.setDataTimeout(TIMEOUT);
        try {
            client.connect(settings.host(), settings.port());
            check(FTPReply.isPositiveCompletion(client.getReplyCode()), "Verbindung abgelehnt", client);
            check(client.login(settings.user(), settings.password()), "Anmeldung fehlgeschlagen", client);
            if (client instanceof FTPSClient secure) {
                secure.execPBSZ(0);
                secure.execPROT("P");
            }
            client.enterLocalPassiveMode();
            check(client.setFileType(FTP.BINARY_FILE_TYPE), "Binärmodus nicht möglich", client);
            check(client.changeWorkingDirectory(settings.path()), "Verzeichnis " + settings.path() + " nicht gefunden", client);
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                check(client.storeFile(file.getKey(), new ByteArrayInputStream(file.getValue())),
                        "Hochladen von " + file.getKey() + " fehlgeschlagen", client);
            }
            client.logout();
        } finally {
            if (client.isConnected()) client.disconnect();
        }
    }

    private static void check(boolean success, String message, FTPClient client) throws IOException {
        if (!success) {
            String reply = client.getReplyString();
            throw new IOException(message + (reply == null ? "" : " (" + reply.trim() + ")"));
        }
    }

    @Override
    public String description() {
        return (settings.tls() ? "FTPS " : "FTP ") + settings.host() + settings.path();
    }
}
