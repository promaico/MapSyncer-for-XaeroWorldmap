# SpawnMap

Fabric-Mod für Minecraft 26.3 (Java 25). Der Server erzeugt vorab Xaero-World-Map-Daten für einen
festen Bereich (Standard: -1000..1000 in X und Z) und liefert sie an Clients mit Xaero's World Map.
Ein Vanilla-Client kann weiterhin beitreten; der Server registriert nichts in Registries.

Fork von [MapSyncer](https://github.com/RuoChennn/MapSyncer-for-XaeroWorldmap) von Ruo_Chen
(Tag `1.0.4beta2`). Lizenz: GPL-3.0, siehe `LICENSE` und `NOTICE.md`.

Bauen: `./gradlew build` (Jar unter `mod/build/libs/`). Tests des Kerns: `./gradlew :core:test`.

Entwurf und Plan: `docs/superpowers/`.
