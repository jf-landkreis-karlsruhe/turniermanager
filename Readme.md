# Turniermanager

Verwaltet ein Indiaca-Turnier mit beliebig vielen Altersgruppen: Spielplan, Qualifikation und Hauptrunde,
Anzeige für die Halle, Ergebnisse, Ausdrucke und ein Live-Ticker für die Website.

- [Ausprobieren](#ausprobieren)
- [Im echten Betrieb starten](#im-echten-betrieb-starten)
- [Turnier vorbereiten](#turnier-vorbereiten)
- [Am Turniertag](#am-turniertag)
- [Wenn etwas dazwischenkommt](#wenn-etwas-dazwischenkommt)
- [Website-Export (Live-Ticker)](#website-export-live-ticker)
- [Backup einspielen](#backup-einspielen)
- [Entwicklung](#entwicklung)
- [Begriffe](#begriffe)

| Adresse | Was dort läuft |
|---|---|
| http://localhost:8081 | **Turniermanager**, die Startseite für alles |
| http://localhost:8082 | Turnier einrichten, auch über die Startseite erreichbar |
| http://localhost:8083 | Live-Ticker, nur in der Preview (sonst auf der Website) |
| http://localhost:8080 | Backend |

---

## Ausprobieren

Die Preview startet alles mit einem fertigen Testturnier. Nötig ist nur Docker, unter Windows in einem
WSL-Terminal.

```bash
cd deploy/preview
./start-preview.sh                  # Starten
./start-preview.sh --reset          # Daten löschen und mit kleinem Testturnier neu starten
./start-preview.sh --reset --gross  # Daten löschen und mit großem Testturnier neu starten
./start-preview.sh --build          # Nach Änderungen am Code neu bauen, Daten bleiben
./start-preview.sh --clean          # Alles stoppen, Daten löschen
```

Das kleine Turnier hat 13 Mannschaften. Das große hat 22, 14 und 5 Mannschaften auf vier Feldern, die
Kindergruppe beginnt zwei Stunden später. Seine Uhrzeiten richten sich nach dem Start: Die erste Stunde ist
gespielt, das nächste Zeitfenster beginnt wenige Minuten später.

Preview und echter Betrieb nutzen dieselben Ports und können nicht gleichzeitig laufen.

---

## Im echten Betrieb starten

1. Im Ordner `deploy` eine Datei `.env` anlegen:

   ```bash
   # Adresse dieses Rechners im Netzwerk, damit auch andere Geräte zugreifen können
   BACKEND_URL=192.168.0.10:8080

   # Unter Linux und WSL: Ausgabe von "id -u" und "id -g"
   UID=1000
   GID=1000

   # Nur für den Live-Ticker auf der Website, siehe "Website-Export"
   FTP_HOST=
   FTP_USER=
   FTP_PASS=
   ```

   `BACKEND_URL` wird im Browser verwendet. Mit `localhost:8080` (Standard) funktioniert der Turniermanager nur
   auf dem Rechner selbst, nicht auf anderen Laptops oder Anzeigen.

2. Starten:

   ```bash
   cd deploy
   docker compose pull
   docker compose up -d
   ```

3. http://localhost:8081 öffnen, auf anderen Geräten mit der Adresse des Rechners, zum Beispiel
   http://192.168.0.10:8081.

`docker compose stop` hält alles an, `docker compose up -d` startet es wieder. Die Daten liegen in
`deploy/data01` und bleiben erhalten.

**Welche Version läuft?** `docker compose pull` lädt die zuletzt veröffentlichte Version. Veröffentlicht wird,
sobald ein Git-Tag gepusht wird. Einen Stand ohne Tag baut man selbst, dann `docker compose pull` weglassen:

```bash
# Im Hauptverzeichnis
docker build -t ghcr.io/jf-landkreis-karlsruhe/turnier-backend:latest TurnierManagerBackend
docker build -t ghcr.io/jf-landkreis-karlsruhe/turnier-frontend:latest frontend
docker build -t ghcr.io/jf-landkreis-karlsruhe/turnier-admin:latest admin
```

**Neues Turnier:** Eine Datenbank enthält genau ein Turnier. Für das nächste alles stoppen und die alten Daten
beiseitelegen, beim Start entsteht eine leere Datenbank:

```bash
cd deploy
docker compose down
mv data01 data01-alt
docker compose up -d
```

---

## Turnier vorbereiten

Auf der Startseite „Turnier einrichten“ öffnen und der Reihe nach ausfüllen:

1. **Configure Tournament:** Name, Datum, Beginn, Spielzeit und Pause zwischen den Spielen.
2. **Age Group Management:** Altersgruppen anlegen.
3. **Pitch Management:** Spielfelder anlegen. Jedes Feld gehört zu genau einer Altersgruppe.
4. **Team Management:** Mannschaften eintragen, unter „Bulk Upload Teams“ mehrere auf einmal (eine pro Zeile).
5. **Start Qualification Round:** Spielplan erzeugen. Danach lässt sich die Qualifikation nicht noch einmal starten.
   - *Umfang:* jeder gegen jeden, oder so viele Spiele, wie bis zu einer Endzeit passen. Dabei spielen alle
     Mannschaften einer Gruppe möglichst gleich oft.
   - *Zeit für Pausen:* bleibt bis zur Endzeit frei, zum Beispiel für das Mittagessen.
   - *Spätere Startzeit pro Altersgruppe:* zum Beispiel für die Kindergruppe.

Der **Turnier-Planer** rechnet vorab aus, ob Mannschaften, Ligen und Spielzeit in den Tag passen. Er ändert
nichts am Turnier.

**Anzeigen in der Halle:** Auf der Startseite gibt es je Altersgruppe „Spielübersicht“, „Ergebnisse“ und beides
zusammen. Über „Anzeige einstellen“ oben rechts lassen sich das automatische Scrollen abschalten und der
Abstand zum Rand vergrößern, falls der Bildschirm etwas abschneidet. Das gilt nur für den jeweiligen Browser.

**Ausdrucke:** Im Bereich „Admin“ gibt es Schiedsrichterzettel je Feld und Turnierergebnisse je Altersgruppe.

---

## Am Turniertag

### Spielleiter: Spiele starten und beenden

Alle Altersgruppen spielen in gemeinsamen Zeitfenstern. Im Bereich „Spielleiter“ steht das nächste oben.

1. **Spiel starten** (▶): Der Anpfiff ertönt und die Uhr läuft.
2. Zur Halbzeit und zum Ende kommen die Signale von selbst.
3. **Spiel beenden** (Pfeil rechts oben): Danach rückt das nächste Zeitfenster nach. Hat es länger gedauert,
   verschiebt sich der restliche Plan automatisch mit.

Die Seite am besten nur auf einem Rechner öffnen und nicht neu laden, solange Spiele laufen. Mit dem Schalter
oben rechts lassen sich Spiele anhalten und zurücksetzen.

### Admin: Ergebnisse eintragen

Im Bereich „Admin“ stehen alle Spiele der Runde. Beendete Spiele sind gelb, dort das Ergebnis eintragen und
speichern. Gespeicherte Spiele sind grün und lassen sich weiterhin korrigieren. Orange heißt: geändert, aber
noch nicht gespeichert.

### Wechsel in die Hauptrunde

1. Alle Spiele beenden und **alle Ergebnisse eintragen**. Spiele ohne Ergebnis werden beim Wechsel gelöscht.
2. Im Bereich „Admin“ über das Zahnrad einstellen: Mannschaften je Liga für jede Altersgruppe, Spielzeit,
   Pausenzeit und bei Bedarf eine feste Startzeit.
3. **Nächste Runde** drücken. Das lässt sich nicht rückgängig machen.

Die Mannschaften werden nach ihrer Tabelle in Ligen eingeteilt, die besten in Liga 1. Dort spielt jeder gegen
jeden.

---

## Wenn etwas dazwischenkommt

| Situation | Lösung |
|---|---|
| Pause einfügen | Admin → „Pause einfügen“, für alle oder eine Altersgruppe. Die Spiele danach rücken nach hinten. Geht nur für den heutigen Tag. |
| Pause entfernen | Spielleiter → Papierkorb an der Pause |
| Alles später oder früher | Turnier einrichten → „Spielplan bearbeiten“ → „Ab einer Uhrzeit“. Eine negative Zahl zieht die Spiele vor. |
| Spiel auf ein anderes Feld oder eine andere Uhrzeit legen | „Spielplan bearbeiten“ → „Verschieben“ beim Spiel |
| Zwei Spiele tauschen | „Spielplan bearbeiten“ → „Tauschen“ bei beiden Spielen |
| Mannschaft fällt aus oder die Zeit reicht nicht | „Spielplan bearbeiten“ → einzelne Spiele oder alle ab einer Uhrzeit löschen |
| Falsches Ergebnis | Admin → Ergebnis ändern und noch einmal speichern |

Laufende und gespielte Spiele bleiben dabei unverändert. Ist ein Feld schon belegt oder müsste eine Mannschaft
zweimal gleichzeitig spielen, wird die Änderung mit einem Hinweis abgelehnt.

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

Der Live-Ticker selbst ist eine statische Seite: den Inhalt von `live-ticker/` einmalig auf den Webserver
kopieren. `FTP_PATH` muss auf dessen Unterordner `data` zeigen. Texte wie Zeitplan oder Anfahrt stehen dort in
`infos.json` und werden von Hand gepflegt, siehe [live-ticker/README.md](live-ticker/README.md).

### Mehrere Instanzen

Bei mehreren Instanzen lädt nur eine hoch. Sie bekommt die FTP-Daten und in `EXPORT_PEER_URLS` die Adressen
der anderen, zum Beispiel `http://192.168.0.12:8080`. Die anderen Instanzen brauchen keine Einstellung. Fällt
eine von ihnen aus, bleibt ihr letzter Stand auf der Website. Die Altersgruppen müssen unterschiedlich heißen.

### Umstieg von Version 2

Der Container `turnier-sync` entfällt und muss gestoppt werden. Die FTP-Variablen heißen weiter gleich.
`BACKEND_URLS` wird durch `EXPORT_PEER_URLS` ersetzt, dort steht die eigene Instanz nicht mehr mit drin.

---

## Backup einspielen

Der Container `db-backup` sichert die Datenbank alle **10 Minuten** nach `deploy/backups/`, zum Beispiel als
`backup_2026-04-09_14-30.sql`. Das neueste Backup steht alphabetisch am Ende.

Beim Einspielen gehen alle Eingaben verloren, die danach gemacht wurden. Das Backend solange stoppen (aus dem
Hauptverzeichnis, Dateiname anpassen):

```bash
docker compose -f deploy/docker-compose.yml stop turnier-backend
docker exec -i turnier-maria mariadb -u root -proot turnier < deploy/backups/backup_YYYY-MM-DD_HH-MM.sql
docker compose -f deploy/docker-compose.yml start turnier-backend
```

---

## Entwicklung

| Ordner | Inhalt |
|---|---|
| `TurnierManagerBackend` | Backend (Java 21, Spring Boot, MariaDB) |
| `frontend` | Turniermanager (Flutter Web) |
| `admin` | „Turnier einrichten“ (statische HTML-Seiten) |
| `live-ticker` | Live-Ticker für die Website |
| `deploy` | Docker Compose für den Betrieb und die Preview |

Einzeln starten:

```bash
cd TurnierManagerBackend && docker compose up -d && sh ./mvnw spring-boot:run  # Datenbank und Backend
cd frontend && flutter run -d chrome                                           # Frontend
cd admin && python3 -m http.server 8082                                        # Admin-Seiten
```

Das Frontend bettet die Admin-Seiten unter `/verwaltung/` ein. Das übernimmt erst sein Webserver im Container,
beim Start mit `flutter run` die Seiten direkt über Port 8082 öffnen. Heißt der Container nicht
`admin-frontend`, lässt sich das mit `ADMIN_UPSTREAM` (zum Beispiel `mein-admin:80`) am Frontend einstellen.

### Tests

```bash
cd TurnierManagerBackend && sh ./mvnw test  # Backend, nutzt eine In-Memory-Datenbank
cd frontend && flutter test                 # Frontend
cd live-ticker && npm ci && npm test        # Live-Ticker
```

Bei jedem Push laufen alle Tests automatisch auf GitHub (`.github/workflows/test.yml`).

### Veröffentlichen

Ein gepushter Git-Tag baut die Docker-Images und veröffentlicht sie als `latest`:

```bash
git tag 3.0.0
git push origin 3.0.0
```

---

## Begriffe

**Altersgruppe:** Spielt ihr eigenes Turnier auf eigenen Spielfeldern. Es kann beliebig viele geben.

**Runde:** Es gibt zwei. Die Qualifikation teilt die Mannschaften ein, in der Hauptrunde spielen etwa gleich
starke Mannschaften gegeneinander.

**Liga:** Gruppe von Mannschaften einer Altersgruppe, die gegeneinander spielen. In der Qualifikation gibt es
eine je Altersgruppe, in der Hauptrunde mehrere.

**Zeitfenster:** Alle Spiele, die gleichzeitig beginnen, über alle Altersgruppen hinweg.
