# Testen

## Automatische Tests

```
./gradlew :core:test     # reiner Java-Kern (JUnit 5)
./gradlew clean build    # alles, inklusive Mod-Jar unter mod/build/libs/spawnmap-1.0.0.jar
```

## Manuelle Checkliste (vor der Eröffnung)

Voraussetzung: Dedicated Server mit SpawnMap und Fabric API, Welt rund um den Spawn vorgeneriert,
`/spawnmap generate minecraft:overworld` und `... confirm` ausgeführt (siehe Rauchtest unten).
Clients: Minecraft 26.3, Xaero's World Map 1.47.2 (getestetes Ziel).

| # | Prüfung | Erwartet | OK |
|---|---|---|---|
| M1 | Vanilla-Client (ohne Mods) tritt bei und spielt 2 Minuten. | Beitritt ohne Fehler, im Serverlog kein `spawnmap`-Fehler. Im Chat höchstens eine leere/unsichtbare Zeile (Fair-Play-Codes; mit `sendFairPlayCodes: false` gar keine). | [ ] |
| M2 | Client nur mit SpawnMap, ohne Xaero, tritt bei. | Eine Logzeile `Xaero's World Map (xaeroworldmap) is not installed`, keine Fehler, es wird nichts angefordert. | [ ] |
| M3 | Client mit Xaero 1.47.2 und SpawnMap tritt bei, Weltkarte öffnen. | Nach der Beitrittsverzögerung (`joinDelaySeconds`, 10 s) erscheint der Bereich ±1000 ohne Erkunden, außerhalb nichts. Im Log keine Warnung `does not match (missing ...)`. Ferne Regionen erscheinen nacheinander (ca. eine pro Tick) ohne erneuten Beitritt. Erscheint die Karte nicht sofort, steht einmalig im Chat `SpawnMap: Karte erscheint nach dem nächsten Join`. | [ ] |
| M4 | Im Bereich selbst erkunden, trennen, neu beitreten. | Eigene Kacheln bleiben erhalten. Beim zweiten Beitritt wird nichts angefordert: keine Anfrage, im Client-Log `Nichts anzufordern; keine Anfrage gesendet.` Eine danach gelöschte Region kommt mit `/spawnmapclient sync` sofort wieder (in dieser Sitzung noch keine Anfrage); nach einer Lieferung in derselben Sitzung erst 300 s nach deren Ende. | [ ] |
| M4b | Mit Xaero, aber **vor** der Erzeugung am Spawn herumlaufen (Xaero kartiert die Mitte selbst). Dann `generate … confirm`, ohne neu beizutreten. | Ohne Rejoin kommt ein neues Angebot (Server-Log `Neues Angebot für 1 Spieler …`). Auch die mittleren Regionen werden einmal durch die Serverkarte ersetzt, keine schwarze Fläche mit Sichtkreis. Danach erneut am Spawn erkunden, neu `generate … confirm`: Diese Regionen werden **nicht** mehr ersetzt. | [ ] |
| M5 | Nether erzeugen (`generate minecraft:the_nether`, `confirm`, ohne Spieler online), dann `/spawnmap enable minecraft:the_nether`. Mit einem Client testen, der **noch nie im Nether war** (kein `DIM-1`-Ordner bei Xaero): neu beitreten (`/spawnmapclient sync` liefert keine neu freigeschaltete Dimension), dann den Nether betreten, dann neu beitreten. | Vor dem ersten Besuch kommt nichts aus dem Nether; im Client-Log einmal `Dimension minecraft:the_nether noch nicht besucht`. Nach Besuch und Neubeitritt kommt die Nether-Karte an, mit allen Höhlenebenen unter der Decke (Ordner `DIM-1/mw$.../caves/0` bis `caves/7`): Im Höhlenmodus ist die Karte auf jeder Höhe von Y 0 bis 127 zu sehen, nicht nur auf Y 48–63. Variante ohne Neubeitritt: nach dem Betreten `/spawnmapclient sync` (sofort möglich, wenn beim Beitritt nichts angefordert wurde, sonst 300 s nach der letzten Lieferung). Erscheint die Karte nicht sofort, einmal `SpawnMap: Karte erscheint nach dem nächsten Join`, nach dem nächsten Beitritt ist sie da. | [ ] |
| M6 | Fair-Play (`sendFairPlayCodes: true`): in Xaero Höhlenmodus und Radar prüfen. | Höhlenmodus in der Oberwelt gesperrt, im Nether erlaubt, Entitäten-Radar aus. | [ ] |
| M7 | Verbindung während der Übertragung trennen (z. B. großer Bereich), neu beitreten. | Übertragung läuft erneut und endet vollständig; keine `*.spawnmap.tmp`-Dateien und keine halben Zips im Xaero-Ordner. | [ ] |
| M8 | `/spark profiler` während der Lieferung an mindestens 2 Clients. | Median-MSPT steigt um höchstens 1 ms. | [ ] |

Zusätzlich:
- `/spawnmapclient sync` direkt nach einer Lieferung: `Bitte noch N Sekunde(n) warten.`; während einer Übertragung: `Es läuft bereits eine Übertragung.`
  Im Serverlog darf keine Meldung zu verworfenen Anfragen stehen.
- Mit SpawnMap auf dem Client und als OP: `/spawnmap status` (Server-Befehl) antwortet vom Server, `/spawnmapclient sync` (Client-Befehl) antwortet vom Client. Keiner der beiden endet mit „Incorrect argument for command“.
- Wird eine Dimension erzeugt oder freigeschaltet, während Spieler online sind, bekommen diese ohne Rejoin ein neues Angebot (Server-Log `Neues Angebot für N Spieler, die schon online sind.`), und die Karte kommt an. Läuft gerade eine Lieferung an sie, kommt das neue Angebot direkt danach.
- Ungültige Konfiguration (z. B. unbekanntes Feld): SpawnMap bleibt deaktiviert, deutscher Fehler im Log; nach Korrektur `/spawnmap reload`. Beitretende Spieler bekommen trotzdem die Fair-Play-Zeile.
- `generate` für eine Dimension ohne Regionsdateien im Gebiet (z. B. End nicht vorgeneriert): Meldung `wurde nichts erzeugt (0 OK, ...)` mit Grund; `status` zeigt weiter die vorherige Erzeugung.

## Server-Rauchtest (Erzeugung und Admin-Befehle)

Prüft die Erzeugung von Anfang bis Ende auf einem echten Dedicated Server aus der Entwicklungsumgebung.
`mod/run/` ist in `.gitignore` (über `run/`).

1. Laufverzeichnis vorbereiten:

   ```
   mkdir -p mod/run
   printf 'eula=true\n' > mod/run/eula.txt
   printf 'level-seed=1\nonline-mode=false\nserver-port=25599\n' > mod/run/server.properties
   ```

2. Server starten: `./gradlew :mod:runServer --console=plain`. Warten, bis im Log `Done (` steht.
   Beim ersten Start wird `mod/run/config/spawnmap-server.json` mit den Standardwerten angelegt.

3. In der Server-Konsole eingeben:

   ```
   spawnmap status
   spawnmap generate minecraft:overworld
   spawnmap generate minecraft:overworld confirm
   ```

   Erwartet: zuerst eine Warnung mit dem Hinweis auf `... confirm` (60 Sekunden gültig), dann
   `SpawnMap: Speichere alle Chunks ...`, `Erzeugung für minecraft:overworld gestartet (16 Regionen, 1 Thread(s))`
   und nach kurzer Zeit `Erzeugung für minecraft:overworld fertig: Regionen N OK, 0 fehlgeschlagen, M übersprungen`
   mit N >= 1. In einer frischen Welt gibt es nur die Regionen rund um den Spawn; die übrigen werden übersprungen.

4. Danach `spawnmap status` (zeigt die Zahl der Dateien und den Zeitpunkt der Erzeugung) und `stop`.

5. Prüfen:
   - `mod/run/world/spawnmap/manifest.json` existiert und nennt `minecraft:overworld` mit mindestens einer Region.
   - `mod/run/world/spawnmap/cache/null/surface/*.zip` existieren.
   - `mod/run/world/spawnmap/staging/` ist leer oder fehlt.
   - `grep -E "ERROR.*(spawnmap|SpawnMap)" mod/run/logs/latest.log` findet nichts.

Weitere Befehle zum Ausprobieren: `spawnmap disable minecraft:overworld`, `spawnmap enable minecraft:overworld`,
`spawnmap reload`. Ein zweites `... confirm` ohne neue Warnung wird abgelehnt; während eine Erzeugung läuft, wird
jede weitere abgelehnt.

### Automatisch (Git Bash)

Die Befehle lassen sich per Pipe in die Konsole schreiben; das Skript wartet auf `Done (` im Log:

```
( while ! grep -q "Done (" mod/run/logs/latest.log 2>/dev/null; do sleep 1; done; sleep 3
  echo "spawnmap generate minecraft:overworld"; sleep 2
  echo "spawnmap generate minecraft:overworld confirm"; sleep 30
  echo "spawnmap status"; sleep 2; echo "stop"; sleep 60 ) | ./gradlew :mod:runServer --console=plain
```

Vorher `mod/run/logs/latest.log` löschen, sonst greift das `Done (` des letzten Laufs.
