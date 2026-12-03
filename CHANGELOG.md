# Changelog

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
