# Testen

## Automatische Tests

```
./gradlew :core:test     # reiner Java-Kern (JUnit 5)
./gradlew build          # alles, inklusive Mod-Jar unter mod/build/libs/
```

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
