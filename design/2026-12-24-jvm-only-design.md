# Nur noch JVM: ein Image, kein Native Image, keine CLI

Stand: 2026-12-24, Branch `feature/performance-optimization`

## Warum

Das Native Image (GraalVM Community) startet schnell und braucht wenig Speicher, schafft aber nur 62 % (Dokumente) bzw. 29 % (Downloads) des Durchsatzes der JVM. Aufholen kann es nur mit G1 und PGO, beides gibt es nur in Oracle GraalVM (Lizenz GFTC). Ein Start in rund 3 Sekunden reicht. Der doppelte Weg nativ/JVM kostet dafür viel Pflege.

## Ziele

- Ein Image, das immer auf der JVM läuft, mit und ohne Plugins.
- Durchsatz mindestens 95 % der heutigen JVM (`-Xmx1g`, Temurin 25).
- Speicher möglichst auf dem Niveau des Native Image: rund 330 MB im Leerlauf, 675 MB unter Dokumentenlast.
- Start in rund 3 Sekunden.
- Bauen mit einem normalen JDK 25.

## Nicht-Ziele

- Keine Änderung an der HTTP-API und an der Konfiguration in der Datenbank.
- Keine Heapdumps, kein JFR, kein Speicher-Monitor und kein jemalloc im Startskript.
- Die Native-Metadaten in `mongodb-driver` bleiben, sie sind für dessen Nutzer.
- Die Benchmark-Skripte kommen nicht ins Repo.

## Ansätze

| Neustart nach `DELETE /system` | Folge |
|---|---|
| **A: `start.sh` startet neu (gewählt)** | verhält sich wie heute, das Skript muss Signale weiterreichen |
| B: `exec java`, Docker startet neu | einfacher, aber ohne Restart-Policy bleibt der Server aus |

## Was entfällt

- Modul `mongocamp-cli`. Plugins lädt der Server schon selbst (`PluginService.loadPlugins`, `PluginDownloadService`).
- `META-INF/native-image`, `MongoCampFeature`, die Klassen unter `graal/substitution`, `project/NativeImageGenerateMetadataFiles.scala` und die GraalVM-Abhängigkeiten in Library und Server.
- Tests, die nur Native-Metadaten prüfen (`EventSystemSuite` teilweise, `ClassIndexSuite` teilweise). Tests des Verhaltens bleiben.
- `prepare-build.sh`, `prepare-build-upx.sh`, `DockerfileJVMCached`, `-cached`-Tags, `native_test.yml`, die Variable `MODE`.

Vor dem Löschen wird je Datei geprüft, ob sie auch auf der JVM gebraucht wird (z. B. `ClassIndex`, `JvmService` der Library).

## Was neu ist

### Dockerfile

1. **build:** JDK 25, sbt, sammelt den Server und alle Abhängigkeiten als JARs in ein Verzeichnis mit fester Reihenfolge.
2. **aot** (nur falls die Messung dafür spricht): startet MongoDB (`mongocamp/mongodb`) und den Server mit derselben JRE wie im fertigen Image, erzeugt kurze Last, schreibt den AOT-Cache.
3. **Image:** Temurin 25 JRE, JARs, `start.sh`. Plugins kommen zur Laufzeit in einen eigenen Class Loader, der Klassenpfad des Caches bleibt dadurch gleich.

### start.sh

- Heap aus dem Speicherlimit des Containers (cgroup v1/v2) mit Obergrenze. Eigene Werte in `SERVER_OPTS` (`-Xmx`, `MaxHeapSize`, `MaxRAMPercentage`, `Use…GC`) haben Vorrang.
- GC, Compact Object Headers und Rückgabe von Speicher als Standard, `MALLOC_ARENA_MAX=2`. Die Werte legt die Messung fest.
- Passt der AOT-Cache nicht zu den Optionen, startet die JVM ohne ihn.
- Reicht `TERM` und `INT` an Java weiter und wartet, bis laufende Anfragen beendet sind.
- Startet neu, wenn der Server mit dem vereinbarten Exit-Code endet. Jeder andere Code beendet den Container mit diesem Code.
- Schreibt beim Start eine Zeile mit den selbst gewählten Werten. `SERVER_OPTS` wird nicht ausgegeben, es kann Geheimnisse enthalten.
- Ist `MODE` gesetzt, folgt ein Hinweis, dass die Variable keine Wirkung mehr hat.

### Server

`DELETE /system` beendet den Server mit dem Exit-Code für den Neustart, mit `force=true` mit 0. Die Ereignisdatei im Temp-Verzeichnis entfällt. Die Beschreibung des Endpunkts wird angepasst.

### CI

- Alle Workflows bauen mit Temurin 25 statt GraalVM.
- `native_test.yml` wird zu `image_test.yml`: baut das Image und lässt `mongocamp-server/testFull` dagegen laufen, dazu Prüfungen für Stopp, Neustart und Heap-Berechnung.

## Prüfung

- `sbt testFull` und der Test gegen das Image sind grün.
- `docker stop` beendet laufende Anfragen sauber, `DELETE /system` startet neu, `force=true` beendet den Container.
- Ein Plugin aus `PLUGINS_MODULES` und eines aus dem Plugin-Verzeichnis laden.
- Lange Messung gegen die heutige JVM und das Native Image, auf arm64. amd64 folgt vor dem Release.

## Version

2.0.0, weil `MODE` und die `-cached`-Tags entfallen. Die Doku nennt die Änderung.

## Offen bis zur Messung

- AOT-Cache ja oder nein: spart rund 1,4 s beim Start, Dokumentlisten waren in den kurzen Läufen aber rund 30 % langsamer.
- GC und Heap-Obergrenze. Bisher vorn: G1 mit 512 MB.
- Entschieden am 2026-12-25: G1, Heap ist das Container-Limit abzüglich des gemessenen Bedarfs daneben (205 MB und 20 % des Limits, bis 2026-12-26 waren es 256 MB und 10 %), ohne Limit 512 MB.
- Entschieden am 2026-12-25: Uploads schreiben ihre temporäre Datei schrittweise auf die Platte. Mit 512 MB beendete das System den Container sonst: 402 MB Server und 99 MB noch nicht geschriebene Dateidaten (3 von 4 Läufen, danach 0 von 4). Bei mittleren Dateien und 512 MB kostet das bis zu einem Drittel Durchsatz.
- Welche Optionen zur Speicherrückgabe bleiben, einzelne davon bremsen Downloads.
