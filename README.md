# SpawnMap

Fabric-Mod für Minecraft 26.3 (Java 25, Fabric Loader ≥ 0.20.1). Der Server erzeugt vorab
Xaero-World-Map-Daten für einen festen Bereich je Dimension und liefert sie beim Beitritt an Spieler,
die SpawnMap und Xaero's World Map haben. So sehen alle den Spawn-Bereich auf der Karte, ohne ihn
erkundet zu haben. Eigene Kartendaten der Spieler werden nie überschrieben.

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

`/spawnmap sync` fordert erneut an, was der Server beim Beitritt angeboten hat (z. B. eine gelöschte Datei).
Neu freigeschaltete oder neu erzeugte Dimensionen kommen erst beim nächsten Beitritt. Frühestens 300 Sekunden nach der letzten Lieferung; sonst meldet der Befehl, wie
lange noch zu warten ist.

## Konfiguration

Datei: `config/spawnmap-server.json`. Fehlende Felder nehmen den Standardwert. Unbekannte Felder oder
ungültige Werte sind Fehler (siehe unten). Standardinhalt:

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
| `areas.<dimension>` | je ±1000 | Bereich in Blockkoordinaten, Grenzen inklusive. Höchstens 64 Regionen (je 512×512 Blöcke) je Dimension. Nur hier genannte Dimensionen sind möglich. |
| `enabledByDefault` | `["minecraft:overworld"]` | Freigeschaltete Dimensionen bei der ersten Welt-Initialisierung. Danach gilt `state.json` (per `enable`/`disable` geändert). |
| `generationThreads` | `1` | Threads für die Erzeugung. |
| `delivery.globalKBps` | `2048` | Gesamte Sendegeschwindigkeit in KB/s (16 bis 65536). |
| `delivery.perPlayerKBps` | `512` | Je Spieler in KB/s (16 bis 65536). |
| `delivery.maxConcurrentPlayers` | `4` | Gleichzeitig belieferte Spieler (1 bis 64). |
| `delivery.partSizeBytes` | `131072` | Größe eines Pakets (16384 bis 262144). |
| `joinDelaySeconds` | `10` | Wartezeit nach dem Beitritt, bevor das Angebot gesendet wird. |
| `sendFairPlayCodes` | `true` | Sendet beim Beitritt die Xaero-Fair-Play-Codes: Höhlenmodus in der Oberwelt und Radar aus, Höhlenmodus im Nether erlaubt. Auf `false`, wenn nicht gewünscht. |

Fehlerfall: Ist die Datei beim Start ungültig, bleibt SpawnMap deaktiviert und das Log nennt auf Deutsch
das fehlerhafte Feld. Datei korrigieren und `/spawnmap reload`. Änderungen an der Datei wirken erst nach
`/spawnmap reload`. Wird ein Bereich geändert, danach die Dimension neu erzeugen (`status` weist darauf hin).

## Typischer Ablauf

1. Welt rund um den Spawn vorgenerieren (z. B. mit Chunky) und den Server laufen lassen.
2. `/spawnmap generate minecraft:overworld`, dann `/spawnmap generate minecraft:overworld confirm`.
   Oberwelt ist standardmäßig freigeschaltet; Spieler erhalten die Karte beim nächsten Beitritt.
3. Am Eröffnungstag Nether und End: jeweils `generate ...` und `confirm`, dann
   `/spawnmap enable minecraft:the_nether` bzw. `/spawnmap enable minecraft:the_end`.
4. Spieler, die schon online sind, bekommen die neue Dimension erst beim nächsten Beitritt.
   Am Eröffnungstag deshalb alle Online-Spieler bitten, neu beizutreten (`/spawnmap sync` hilft hier nicht).

Nur Regionen, die tatsächlich Chunks enthalten, werden geliefert. Nether: Oberfläche und Höhlenebene,
Oberwelt und End: nur Oberfläche.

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
