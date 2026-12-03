# Changelog

## 1.0.4

- Fix: Die Nether-Höhlenebenen passten nicht zu Xaeros eigenem Höhlenmodus. SpawnMap scannte jede Ebene ab ihrer
  Oberkante nur 15 Blöcke tief; Xaero startet an der Decke über dem Spieler (höchstens Füße + 4) und scannt
  standardmäßig 30 Blöcke tief. Jetzt startet jede Ebene in ihrer Mitte (Y 8, 24, …, 120) mit Tiefe 30, und der
  Konverter kann mitten in einer 16er-Section beginnen. Den Nether nach dem Update einmal neu erzeugen:
  `/spawnmap generate minecraft:the_nether confirm`.

## 1.0.3

- Fix: Für den Nether wurde nur die Höhlenebene Y 48–63 erzeugt; im Höhlenmodus war die Karte auf jeder anderen
  Höhe leer. Jetzt werden alle Ebenen von Y 0 bis 127 erzeugt (8 statt 1, die Nether-Daten werden entsprechend
  größer). Den Nether nach dem Update einmal neu erzeugen: `/spawnmap generate minecraft:the_nether confirm`.

## 1.0.2

- Neu: Spieler, die schon online sind, bekommen nach `/spawnmap generate … confirm` oder `/spawnmap enable …`
  automatisch ein neues Angebot; ein Rejoin ist nicht mehr nötig. Jedes Hello des Servers erlaubt genau eine
  Anfrage, die 300-Sekunden-Sperre gilt nur noch für `/spawnmapclient sync`.
- Neu: Regionen, die ein Spieler schon vor SpawnMap selbst kartiert hat (z. B. Mod erst nachträglich installiert,
  oder Xaero war schneller als die Lieferung), werden einmalig durch die Serverkarte ersetzt. Was SpawnMap
  geschrieben hat und der Spieler danach selbst erkundet, wird weiterhin nie überschrieben.

## 1.0.1

- Fix: Der Client-Befehl hieß ebenfalls `/spawnmap` und verdeckte bei Spielern mit SpawnMap alle Server-Befehle
  (`/spawnmap status` usw. endeten mit „Incorrect argument for command“). Er heißt jetzt `/spawnmapclient sync`.

## 1.0.0 – Fork von MapSyncer 1.0.4beta2

Erste Version von SpawnMap, ein schlanker Fork von MapSyncer (Ruo_Chen), Tag `1.0.4beta2`.

- Nur Dedicated Server, Minecraft 26.3, Fabric (Java 25).
- Der Server erzeugt Xaero-World-Map-Daten vorab für einen festen Bereich je Dimension
  (Standard -1000..1000 in X und Z) und liefert sie beim Beitritt an Clients mit SpawnMap.
- Admin-Befehle `/spawnmap status|generate|enable|disable|reload` (Berechtigung `spawnmap.admin`).
- Client: `/spawnmap sync`, Lieferung nur in fehlende oder von SpawnMap selbst geschriebene Regionen;
  eigene Kartendaten der Spieler werden nie überschrieben.
- Fair-Play-Codes für Xaero (optional, Standard an).
- Der Server registriert nichts in Registries: Vanilla-Clients können beitreten.
- Entfernt gegenüber MapSyncer: LAN/Singleplayer, inkrementelle und zeitgesteuerte Updates, Radius-Regeln,
  MapPackager, Forge/NeoForge, andere Minecraft-Versionen, Wegpunkte, Voxy.
