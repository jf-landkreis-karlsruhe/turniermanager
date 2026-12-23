## Backup & Restore

### Automatische Backups

Der `db-backup`-Service in `Deploy/docker-compose.yml` erstellt automatisch alle **10 Minuten** ein Datenbank-Backup der `turnier`-Datenbank.

Die Backup-Dateien werden im Verzeichnis `Deploy/backups/` gespeichert und haben folgendes Format:

```
backup_YYYY-MM-DD_HH-MM.sql
```

Beispiel: `backup_2026-04-09_14-30.sql`

Da das Format mit Datum und Uhrzeit beginnt, sind die Dateien **lexikografisch nach Zeitpunkt sortiert** – das neueste Backup steht am Ende einer alphabetischen Auflistung.

### Backup einspielen

Um ein Backup wiederherzustellen, folgenden Befehl aus dem Wurzelverzeichnis des Repositories ausführen (Dateiname entsprechend anpassen):

```bash
docker exec -i turnier-maria mariadb -u root -proot turnier < Deploy/backups/backup_YYYY-MM-DD_HH-MM.sql
```

**Hinweis:** Vor dem Einspielen sollte der Backend-Service gestoppt werden, damit keine aktiven Datenbankverbindungen bestehen:

```bash
docker compose -f deploy/docker-compose.yml stop turnier-backend
docker exec -i turnier-maria mariadb -u root -proot turnier < deploy/backups/backup_YYYY-MM-DD_HH-MM.sql
docker compose -f deploy/docker-compose.yml start turnier-backend
```

---

## Admin-Oberfläche

Die Seiten aus `admin/` sind im Turniermanager unter „Turnier einrichten“ eingebettet. Der Webserver des
Frontends leitet dafür `/verwaltung/` an den Container `admin-frontend` weiter. Heißt er anders, lässt sich das
mit `ADMIN_UPSTREAM` (zum Beispiel `mein-admin:80`) am Frontend-Container einstellen. Direkt über Port 8082
bleibt die Oberfläche ebenfalls erreichbar.

---

## Website-Export (Live-Ticker)

Das Backend schreibt die Turnierdaten alle 30 Sekunden als JSON-Dateien auf den Webserver, wo der
Live-Ticker (`live-ticker/`) sie anzeigt. Status, manueller Upload und Pausieren: Admin-Oberfläche, Seite
„Website-Export“.

Eingerichtet wird der Export über Umgebungsvariablen des Backends, am einfachsten in `deploy/.env`:

| Variable | Beschreibung | Standard |
|---|---|---|
| `FTP_HOST` | FTP-Server, ohne Angabe ist der Export aus | |
| `FTP_PORT` | Port des FTP-Servers | `21` |
| `FTP_USER`, `FTP_PASS` | Zugangsdaten | |
| `FTP_PATH` | Zielverzeichnis auf dem FTP-Server | `/data` |
| `FTP_TLS` | Verschlüsselte Verbindung (FTPS) | `false` |
| `SYNC_INTERVAL` | Abstand der Uploads in Sekunden | `30` |
| `EXPORT_PEER_URLS` | Weitere Instanzen, deren Altersgruppen mit hochgeladen werden (kommasepariert) | |
| `EXPORT_DIRECTORY` | Lokales Verzeichnis statt FTP | |

### Mehrere Instanzen

Bei mehreren Instanzen lädt nur eine hoch. Sie bekommt die FTP-Daten und in `EXPORT_PEER_URLS` die Adressen
der anderen, zum Beispiel `http://192.168.0.12:8080`. Die anderen Instanzen brauchen keine Einstellung. Fällt
eine von ihnen aus, bleibt ihr letzter Stand auf der Website. Die Altersgruppen müssen unterschiedlich heißen.

### Umstieg von Version 2

Der Container `turnier-sync` entfällt und muss gestoppt werden. Die FTP-Variablen heißen weiter gleich.
`BACKEND_URLS` wird durch `EXPORT_PEER_URLS` ersetzt, dort steht die eigene Instanz nicht mehr mit drin.

### Preview-Umgebung

Fuer lokale Entwicklung steht eine Preview-Umgebung bereit, die alle Services inklusive Seed-Daten startet:

```bash
cd deploy/preview
./start-preview.sh          # Starten
./start-preview.sh --build  # Images neu bauen
./start-preview.sh --reset  # Volumes loeschen + neu starten
./start-preview.sh --clean  # Alles stoppen + aufraeumen
./start-preview.sh --reset --gross  # Neu starten mit großem Testturnier
```

Ohne `--gross` entsteht ein kleines Turnier mit 13 Mannschaften. Das große hat 22, 14 und 5 Mannschaften auf
vier Feldern, die Kindergruppe beginnt zwei Stunden später. Die Uhrzeiten richten sich nach dem Start der
Preview: Die erste Stunde ist gespielt, das nächste Zeitfenster beginnt wenige Minuten später.

Ports: Backend :8080, Frontend :8081, Admin :8082, LiveTicker :8083

Die Preview-Umgebung schreibt den Export direkt in das Verzeichnis des Live-Tickers statt per FTP.

---

## Tests

```bash
cd TurnierManagerBackend && sh mvnw test  # Backend, nutzt eine In-Memory-Datenbank
cd frontend && flutter test               # Frontend
cd live-ticker && npm ci && npm test      # Live-Ticker
```

Bei jedem Push laufen alle Tests automatisch auf GitHub (`.github/workflows/test.yml`).

---

## Begriffe

#### Altersklasse
Es gibt 3 Altersklassen, jede Altersklasse spielt ihr eingenes Turnier und hat ihre eigenen Spielfelder (verschiedene Größen)

#### Spielrunde
Es gibt 2 Spielrunden, die Vorrunde um die Mannschaften in der Hauptrunde in Ligen einzuteilen. Die 1. Spielrunde aller Altersklassen soll gleichzeitig fertig sein. Die 2. Spielrunde möglichst ähnlich.

#### Liga
Pro Spielrunde gibt es Ligen. In einer Liga sind nur Mannschaften einer Altersklassen.
