# SpawnMap

Fabric-Mod für Minecraft 26.3 (Java 25, Fabric Loader ≥ 0.20.1). Der Server erzeugt vorab
Xaero-World-Map-Daten für einen festen Bereich je Dimension und liefert sie beim Beitritt an Spieler,
die SpawnMap und Xaero's World Map haben. So sehen alle den Spawn-Bereich auf der Karte, ohne ihn
erkundet zu haben. Die Serverkarte ersetzt eine Region einmalig, auch wenn der Spieler dort schon vor
SpawnMap selbst kartiert hat. Was der Spieler danach selbst erkundet, wird nie mehr überschrieben.

SpawnMap läuft **nur auf Dedicated Servern**. Der Server braucht kein Xaero. Vanilla-Clients können
normal beitreten (der Server registriert nichts in Registries und sendet ihnen keine eigenen Pakete). Einzige Ausnahme: Bei `sendFairPlayCodes: true` (Standard) bekommt jeder beitretende Spieler, auch Vanilla, eine Chat-Systemnachricht aus §-Codes (wirkt wie eine leere Zeile). `sendFairPlayCodes: false` schaltet sie ab.

## Installation

**Server**
1. `spawnmap-1.0.0.jar` und die [Fabric API](https://modrinth.com/mod/fabric-api) in den Ordner `mods/` legen.
2. Server starten. Beim ersten Start entsteht `config/spawnmap-server.json` mit den Standardwerten.

**Client (freiwillig)**
1. `spawnmap-1.0.0.jar`, Fabric API und **Xaero's World Map** in `mods/` legen.
   Xaero's World Map ab 1.40.11 (getestet mit 1.47.2).
2. Ohne Xaero tut SpawnMap auf dem Client nichts (eine Logzeile, keine Fehler).

## Befehle (Server)

Alle brauchen die Berechtigung `spawnmap.admin` (ohne Berechtigungs-Mod: OP-Stufe 2).

| Befehl | Wirkung |
|---|---|
| `/spawnmap status` | Zeigt freigeschaltete Dimensionen, Dateizahl und Zeitpunkt der letzten Erzeugung, laufende Erzeugung und Lieferungen. |
| `/spawnmap generate <dimension>` | Zeigt eine Warnung. Erzeugt noch nichts. |
| `/spawnmap generate <dimension> confirm` | Bestätigung innerhalb von 60 Sekunden: speichert zuerst alle Chunks (`save-all flush`), liest dann die Regionsdateien und ersetzt die SpawnMap-Daten dieser Dimension. Es läuft immer nur eine Erzeugung. |
| `/spawnmap enable <dimension>` | Schaltet die Dimension für Clients frei (wird in `<Welt>/spawnmap/state.json` gespeichert). |
| `/spawnmap disable <dimension>` | Sperrt die Dimension und bricht laufende Lieferungen dieser Dimension ab. |
| `/spawnmap reload` | Liest `config/spawnmap-server.json` neu. Bei ungültiger Datei bleibt die bisherige Konfiguration aktiv. |

Dimensionen sind die Namen aus der Konfiguration, z. B. `minecraft:overworld`, `minecraft:the_nether`, `minecraft:the_end`.

## Befehl (Client)

`/spawnmapclient sync` fordert erneut an, was der Server beim Beitritt angeboten hat (z. B. eine gelöschte Datei
oder eine Dimension, deren Xaero-Ordner beim Beitritt noch fehlte, weil der Spieler noch nie dort war).
Nach `/spawnmap generate … confirm` oder `/spawnmap enable …` bietet der Server Spielern, die schon online sind,
das geänderte Angebot automatisch neu an (sobald keine Lieferung an sie läuft). Ein Rejoin ist nicht nötig.

Wann `sync` erlaubt ist:
- Hat der Client in dieser Sitzung schon eine Anfrage gesendet, frühestens 300 Sekunden nach dem Ende dieser
  Lieferung; sonst meldet der Befehl, wie lange noch zu warten ist.
- Hat er noch keine Anfrage gesendet (war beim Beitritt nichts anzufordern, sendet der Client gar keine
  Anfrage), ist `sync` sofort erlaubt.
- Während eine Übertragung läuft, nie.

Ist nichts anzufordern, sendet auch `sync` keine Anfrage; die 300 Sekunden beginnen dann nicht.

## Konfiguration

Datei: `config/spawnmap-server.json`. Fehlende Felder auf oberster Ebene und in `delivery` nehmen den
Standardwert. Ausnahme `areas`: Steht `areas` in der Datei, ersetzt es die Standardliste vollständig (nur die
genannten Dimensionen gibt es), und jeder Bereich braucht alle vier Felder `minX`, `maxX`, `minZ`, `maxZ`;
ein fehlendes Feld ist ein Fehler. Unbekannte Felder oder ungültige Werte sind Fehler (siehe unten).
Standardinhalt:

```json
{
  "areas": {
    "minecraft:overworld": { "minX": -1000, "maxX": 1000, "minZ": -1000, "maxZ": 1000 },
    "minecraft:the_nether": { "minX": -1000, "maxX": 1000, "minZ": -1000, "maxZ": 1000 },
    "minecraft:the_end": { "minX": -1000, "maxX": 1000, "minZ": -1000, "maxZ": 1000 }
  },
  "enabledByDefault": ["minecraft:overworld"],
  "generationThreads": 1,
  "delivery": {
    "globalKBps": 2048,
    "perPlayerKBps": 512,
    "maxConcurrentPlayers": 4,
    "partSizeBytes": 131072
  },
  "joinDelaySeconds": 10,
  "sendFairPlayCodes": true
}
```

| Feld | Standard | Bedeutung |
|---|---|---|
| `areas.<dimension>` | je ±1000 | Bereich in Blockkoordinaten, Grenzen inklusive; Pflichtfelder `minX`, `maxX`, `minZ`, `maxZ`. Höchstens 64 Regionen (je 512×512 Blöcke) je Dimension. Nur hier genannte Dimensionen sind möglich. |
| `enabledByDefault` | `["minecraft:overworld"]` | Freigeschaltete Dimensionen bei der ersten Welt-Initialisierung. Jeder Eintrag muss in `areas` stehen. Danach gilt `state.json` (per `enable`/`disable` geändert). |
| `generationThreads` | `1` | Threads für die Erzeugung (1 bis 4). |
| `delivery.globalKBps` | `2048` | Gesamte Sendegeschwindigkeit in KB/s (16 bis 65536). |
| `delivery.perPlayerKBps` | `512` | Je Spieler in KB/s (16 bis 65536). |
| `delivery.maxConcurrentPlayers` | `4` | Gleichzeitig belieferte Spieler (1 bis 64). |
| `delivery.partSizeBytes` | `131072` | Größe eines Pakets (16384 bis 262144). |
| `joinDelaySeconds` | `10` | Wartezeit nach dem Beitritt, bevor das Angebot gesendet wird (0 bis 300; empfohlen 3 bis 5, nicht 0, siehe Eröffnungstag). |
| `sendFairPlayCodes` | `true` | Sendet beim Beitritt die Xaero-Fair-Play-Codes: Höhlenmodus in der Oberwelt und Radar aus, Höhlenmodus im Nether erlaubt. Auf `false`, wenn nicht gewünscht. |

Fehlerfall: Ist die Datei beim Start ungültig, bleibt SpawnMap deaktiviert und das Log nennt auf Deutsch
das fehlerhafte Feld. Datei korrigieren und `/spawnmap reload`. Änderungen an der Datei wirken erst nach
`/spawnmap reload`. Wird ein Bereich geändert, danach die Dimension neu erzeugen (`status` weist darauf hin).

## Typischer Ablauf

1. Welt rund um den Spawn in allen drei Dimensionen vorgenerieren (Pregenerator, z. B. Chunksmith oder
   Chunky) und den Server laufen lassen.
2. **Vor dem Start, ohne Spieler online**: alle drei Dimensionen erzeugen, jeweils
   `/spawnmap generate <dimension>` und `/spawnmap generate <dimension> confirm`
   (`minecraft:overworld`, `minecraft:the_nether`, `minecraft:the_end`). Die Erzeugung führt zuerst
   `save-all flush` aus, das kann den Server kurz stocken lassen; deshalb nicht mit vielen Spielern online.
   Erzeugen schaltet nichts frei: Nur die Oberwelt ist standardmäßig freigeschaltet, Nether und End werden
   trotz fertiger Daten nicht ausgeliefert.
3. Erst am Öffnungstag freischalten: `/spawnmap enable minecraft:the_nether` (11.12.) bzw.
   `/spawnmap enable minecraft:the_end` (18.12.). Spieler, die schon online sind, bekommen die neue
   Dimension automatisch neu angeboten, ohne Rejoin.
4. Ein Spieler bekommt die Karte einer Dimension nur, wenn sein Xaero für diese Dimension schon einen Ordner
   hat, d. h. er muss die Dimension **einmal betreten** haben. Vorher wird sie übersprungen (eine Logzeile im
   Client: `noch nicht besucht`). Danach entweder neu beitreten, oder in derselben Sitzung `/spawnmapclient sync`:
   sofort, wenn der Client in dieser Sitzung noch keine Anfrage gesendet hat (z. B. weil beim Beitritt nichts
   anzufordern war), sonst frühestens 300 Sekunden nach dem Ende der letzten Lieferung. Für die Dimension, in
   der der Spieler gerade ist, erscheinen die Regionen meist sofort; sonst steht einmalig
   `SpawnMap: Karte erscheint nach dem nächsten Join` im Chat.

Nur Regionen, die tatsächlich Chunks enthalten, werden geliefert. Nether: Oberfläche über dem Dach und alle
Höhlenebenen von Y 0 bis 127. Xaero rendert im Höhlenmodus ab der Decke über dem Spieler (höchstens Füße + 4) und
legt das Bild in der 16 Blöcke hohen Ebene dieser Starthöhe ab; SpawnMap erzeugt jede Ebene ab ihrer Mitte mit
Xaeros Standard-Höhlentiefe 30. Live weicht der Start daher um höchstens 8 Blöcke ab, und beim Wechsel der
Ebene springt das Bild wie in Xaero selbst.
Oberwelt und End: nur Oberfläche. Findet eine Erzeugung im Gebiet keine Regionsdateien mit Kartendaten
(0 OK), bleiben Manifest und Cache der Dimension unverändert und die Meldung nennt den Grund.

## Eröffnungstag (viele Spieler gleichzeitig)

Beim Start treten viele Spieler fast gleichzeitig bei. Empfohlen in `config/spawnmap-server.json`, danach
`/spawnmap reload`:

- `delivery.maxConcurrentPlayers` auf etwa **12 bis 16** erhöhen (Standard 4), damit nicht 30 Spieler in der
  Warteschlange stehen.
- `delivery.globalKBps` so weit erhöhen, wie der Upload des Servers es erlaubt (z. B. 8192 bei ca.
  100 Mbit/s Upload, mit Luft für das Spiel selbst). `perPlayerKBps` kann bei 512 bleiben.
- `joinDelaySeconds` auf **3 bis 5** setzen (Standard 10). Kürzer bringt die Karte schneller; was Xaero in der
  Wartezeit selbst kartiert, ersetzt die Serverkarte ohnehin einmalig. Ist der Cache beim allerersten Beitritt
  nach einem Serverstart noch nicht geladen, bekommen diese Spieler das Angebot automatisch nach, sobald er
  geladen ist.
- Nether und End vorher erzeugen (siehe oben), nicht während des Betriebs: `generate` führt `save-all flush`
  aus.

## Dateien

- `config/spawnmap-server.json`: Konfiguration
- `<Welt>/spawnmap/state.json`: freigeschaltete Dimensionen
- `<Welt>/spawnmap/manifest.json` und `<Welt>/spawnmap/cache/`: erzeugte Daten
- Client: `spawnmap-ledger.json` im Xaero-Serverordner (merkt, was SpawnMap geschrieben hat)

## Bauen

`./gradlew clean build`, Jar unter `mod/build/libs/spawnmap-1.0.0.jar`. Tests: `./gradlew :core:test`.
Manuelle Prüfungen: `docs/TESTING.md`.

## Lizenz

GPL-3.0, siehe [LICENSE](LICENSE). Fork von [MapSyncer](https://github.com/RuoChennn/MapSyncer-for-XaeroWorldmap)
von Ruo_Chen (Tag `1.0.4beta2`); Details und gebündelte Bibliotheken in [NOTICE.md](NOTICE.md).
