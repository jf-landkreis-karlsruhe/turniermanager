#!/bin/sh
# Testturnier in der Größe des letzten Turniers: 22, 14 und 5 Mannschaften, die Kindergruppe beginnt später.
# Die erste Stunde ist schon gespielt, das nächste Zeitfenster beginnt in wenigen Minuten.
# Wird von seed-data.sh aufgerufen, wenn SEED_DATASET=gross gesetzt ist.
set -e
trap '[ $? -eq 0 ] || echo "FEHLER: Das große Testturnier konnte nicht angelegt werden."' EXIT

API="${BACKEND_URL:-http://turnier-backend:8080}"
DATA_DIR="${DATA_DIR:-/ftp-data}"
# Wie im Backend. Als Regel statt "Europe/Berlin", weil dem Image die Zeitzonendaten fehlen.
export TZ="CET-1CEST,M3.5.0,M10.5.0/3"

PLAY_SECONDS=480
BREAK_SECONDS=120
PLAYED_SECONDS=3600
QUALIFICATION_SECONDS=14400
KIDS_DELAY_SECONDS=7200

post() {
  curl -sSf -X POST "$API$1" -H "Content-Type: application/json" -d "$2"
}

local_time() {
  date -d "@$1" +"%Y-%m-%dT%H:%M:00"
}

clock() {
  date -d "@$1" +"%H:%M"
}

# Legt eine Altersgruppe mit ihren Feldern an und gibt ihre ID aus: create_group NAME FELD...
create_group() {
  name="$1"
  shift
  id=$(post /agegroups/create "{\"name\":\"$name\"}" | sed 's/.*"id":"\([^"]*\)".*/\1/')
  [ -n "$id" ] || return 1
  for pitch in "$@"; do
    post /pitches/create "{\"name\":\"$pitch\",\"allowedAgeGroupId\":\"$id\"}" > /dev/null || return 1
  done
  echo "$id"
}

# Liest einen Mannschaftsnamen je Zeile
create_teams() {
  teams=$(sed "s/.*/{\"name\":\"&\",\"ageGroupId\":\"$1\"}/" | paste -sd, -)
  post /teams/bulk "{\"teams\":[$teams]}" > /dev/null
}

echo "Erstelle großes Testturnier..."
BIS13_ID=$(create_group "Bis 13" "Feld 1" "Feld 2")
AB13_ID=$(create_group "Ab 13" "Feld 3")
KINDER_ID=$(create_group "Kinder" "Feld 4")

create_teams "$BIS13_ID" << 'TEAMS'
Bretten 1
Bretten 2
Bruchsal 1
Bruchsal 2
Bruchsal 3
Ettlingen 1
Ettlingen 2
Flehingen 1
Flehingen 2
Graben-Neudorf
Karlsbad 1
Karlsbad 2
Karlsbad 3
Kürnbach
Linkenheim
Oberderdingen 1
Oberderdingen 2
Rußheim
Stutensee 1
Stutensee 2
Waldbronn
Weingarten
TEAMS

create_teams "$AB13_ID" << 'TEAMS'
Bretten
Bruchsal 1
Bruchsal 2
Ettlingen
Flehingen
Karlsbad 1
Karlsbad 2
Kürnbach
Oberderdingen
Philippsburg
Rußheim
Stutensee 1
Stutensee 2
Weingarten
TEAMS

create_teams "$KINDER_ID" << 'TEAMS'
Löschzwerge Bretten
Löschzwerge Karlsbad
Feuerdrachen Bruchsal
Feuerfüchse Stutensee
Flammenkids Ettlingen
TEAMS

# Das erste offene Zeitfenster beginnt zur nächsten vollen fünften Minute, frühestens in fünf Minuten
NOW=$(date +%s)
NEXT=$(( (NOW + 599) / 300 * 300 ))
START=$(( NEXT - PLAYED_SECONDS ))
END=$(( START + QUALIFICATION_SECONDS ))
KIDS_START=$(( START + KIDS_DELAY_SECONDS ))

post /turnier/create "{\"name\":\"Generalprobe Indiaca-Turnier\",\"startTime\":\"$(local_time $START)\",\"playTimeInSeconds\":$PLAY_SECONDS,\"breakTimeInSeconds\":$BREAK_SECONDS}"

# 30 Minuten bleiben für Pausen frei, die von Hand eingefügt werden
post /turnier/start-qualification "{\"endTime\":\"$(local_time $END)\",\"reservedBreakMinutes\":30,\"startTimePerAgeGroup\":{\"$KINDER_ID\":\"$(local_time $KIDS_START)\"}}" > /dev/null

# Alle Spiele vor dem nächsten Zeitfenster haben schon ein Ergebnis
echo "Trage Ergebnisse der ersten Stunde ein..."
curl -sSf "$API/gameplan/get-all-games-listed-extended" | tr '{' '\n' \
  | sed -n 's/.*"startTime":"\([^"]*\)","gameNumber":\([0-9]*\),.*/\1 \2/p' \
  | while read -r game_start number; do
      if [ "$(printf '%s\n%s\n' "$game_start" "$(local_time $NEXT)" | sort | head -n 1)" = "$game_start" ] \
          && [ "$game_start" != "$(local_time $NEXT)" ]; then
        post /games/score "{\"gameNumber\":$number,\"teamAScore\":$(( number * 7 % 11 + 12 )),\"teamBScore\":$(( number * 5 % 13 + 9 ))}" > /dev/null
      fi
    done

mkdir -p "$DATA_DIR"
cat > "$DATA_DIR/infos.json" << INFOJSON
{
  "lastUpdated": "$(local_time $NOW)",
  "infos": [
    {
      "title": "Zeitplan",
      "content": "- **$(clock $START)** Turnierbeginn\n- **$(clock $KIDS_START)** Beginn der Kindergruppe\n- **$(clock $END)** Ende der Qualifikation"
    },
    {
      "title": "Verpflegung",
      "content": "Unser Kiosk bietet **Getränke**, Kaffee und Kuchen sowie warme Speisen an."
    }
  ]
}
INFOJSON

echo "Turnierbeginn $(clock $START), nächstes Zeitfenster $(clock $NEXT), Kinder ab $(clock $KIDS_START), Qualifikation bis $(clock $END) Uhr."
echo "Seed-Daten erfolgreich erstellt!"
