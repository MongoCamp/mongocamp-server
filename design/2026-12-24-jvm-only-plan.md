# JVM-only Server Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ein Docker-Image, das den Server immer auf der JVM startet, ohne CLI-Modul und ohne GraalVM.

**Architecture:** `start.sh` ist der ENTRYPOINT, wählt JVM-Optionen aus dem Container-Limit, startet Java als Kindprozess und startet ihn bei Exit-Code 75 neu. Das Dockerfile sammelt die JARs mit einer sbt-Task und legt sie zu einer Temurin-JRE.

**Tech Stack:** Scala 3, sbt 2, Temurin 25, bash, Docker, GitHub Actions

**Spec:** `design/2026-12-24-jvm-only-design.md`

## Global Constraints

- Commits als Conventional Commits auf `feature/performance-optimization`, ohne Nennung eines Modells. Kein Push auf `develop` oder `main`, kein Merge.
- sbt immer als `sbt --server --batch -Dsbt.server.autostart=false '<befehl>'`, vor Commits mit Codeänderung `testFull`.
- MongoDB nur als `mongocamp/mongodb`.
- `SERVER_OPTS` hat Vorrang vor allen Standardwerten und wird nie ausgegeben.
- HTTP-API und Konfiguration in der Datenbank bleiben gleich.

## Review Focus

- Container ohne Speicherlimit: der Server startet mit einem festen, dokumentierten Heap.
- `SERVER_OPTS` mit eigenem GC oder Heap: das Skript setzt keine widersprechenden Optionen, die JVM startet.
- `docker stop` während eines Neustarts: der Container endet, statt neu zu starten.
- Absturz des Servers (Exit-Code 1 oder OOM): der Container endet mit diesem Code, keine Endlosschleife.
- Plugin aus dem Verzeichnis, wenn ein AOT-Cache aktiv ist: das Plugin lädt.

---

### Task 1: Neustart über Exit-Code

**Files:** Modify `mongocamp-server/src/main/scala/dev/mongocamp/server/route/ConfigurationRoutes.scala`; Test `mongocamp-server/src/test/scala/dev/mongocamp/server/route/ShutdownExitCodeSuite.scala`

**Interfaces:** Produces `ConfigurationRoutes.exitCode(force: Boolean): Int` (75 ohne, 0 mit `force`), `ConfigurationRoutes.RestartExitCode = 75`

- [ ] Test: `assertEquals(ConfigurationRoutes.exitCode(force = false), 75)` und `assertEquals(ConfigurationRoutes.exitCode(force = true), 0)`, erst rot
- [ ] `shutdown` ruft nach 1 s `System.exit(exitCode(force))`, die Ereignisdatei entfällt, die Beschreibung nennt den Neustart durch das Startskript des Images
- [ ] Test grün, Commit `feat: request a restart of the server with an exit code`

### Task 2: CLI und Native-Teile entfernen

**Files:** Delete `mongocamp-cli/`, alle `META-INF/native-image/`, `mongocamp-library/src/main/java/dev/mongocamp/graal/`, beide `graal/substitution/`, `JvmService.scala` der Library, `project/NativeImageGenerateMetadataFiles.scala`; Modify `build.sbt`, `project/plugins.sbt`, `ClassIndex.java`, `ClassIndexSuite.scala`, `EventSystemSuite.scala`

- [ ] `mcCli` aus Aggregat und Projekten nehmen, `sbt-native-packager` und `jgit` aus `plugins.sbt`, sofern nur vom gelöschten Generator genutzt
- [ ] `ClassIndex`: `serialize`, `deserialize`, `RESOURCE_NAME` entfernen, den Test dazu ebenso
- [ ] `EventSystemSuite`: nur „a failing publish does not throw“ bleibt
- [ ] ungenutzte Funktionen in `CoursierModuleService` (nur von der CLI aufgerufen) entfernen
- [ ] `testFull` mit Temurin 25 grün: beweist, dass GraalVM nicht mehr nötig ist
- [ ] Commit `feat!: remove the CLI and the native image`

### Task 3: JARs sammeln

**Files:** Modify `mongocamp-server/build.sbt`

**Interfaces:** Produces sbt-Task `mongocamp-server/stageJars`, schreibt alle JARs nach `mongocamp-server/target/docker/jars` als `NNN-<name>.jar` in Reihenfolge des Klassenpfads

- [ ] Task implementieren, Prüfung: `java -cp 'mongocamp-server/target/docker/jars/*' dev.mongocamp.server.Server` antwortet auf `/version`
- [ ] Commit `build: collect the jars of the server for the image`

### Task 4: start.sh

**Files:** Create `docker/start.sh`, `docker/test-start.sh`

**Interfaces:** Consumes Exit-Code 75. Umgebungsvariablen: `SERVER_OPTS`, `SERVER_HEAP_MAX_MB`. Testhaken: `JAVA_BIN`, `CGROUP_DIR`

- [ ] `test-start.sh` mit einem falschen `java`, das seine Argumente ausgibt. Fälle: Limit 512/1024/2048 MB, kein Limit, cgroup v1 „unbegrenzt“, eigenes `-Xmx`, eigenes `MaxRAMPercentage`, eigener GC, `MODE` gesetzt, Exit 75 startet neu, Exit 1 endet mit 1, TERM wird weitergereicht, TERM während des Neustarts beendet, `SERVER_OPTS` erscheint nicht im Log
- [ ] Skript schreiben, Werte aus der Messung (`tune3.json`), alle Fälle grün
- [ ] Commit `feat: start script that sizes the JVM for the container`

### Task 5: Dockerfile

**Files:** Modify `Dockerfile`, `build_docker.sbt`; Create `.dockerignore`; Delete `DockerfileJVMCached`, `prepare-build.sh`, `prepare-build-upx.sh`

- [ ] Stufe `build` (`eclipse-temurin:25-jdk`, sbt per Coursier-unabhängigem Launcher), Stufe `aot` nur bei positivem Messergebnis, Endstufe `eclipse-temurin:25-jre`
- [ ] Prüfungen gegen das Image: `/version`, `docker stop` in unter 10 s mit laufendem Download, `DELETE /system` startet neu, `force=true` beendet, Plugin aus Verzeichnis und aus `PLUGINS_MODULES`
- [ ] `build_docker.sbt` ohne `-cached`, Commit `feat!: docker image that runs on the JVM`

### Task 6: CI

**Files:** Rename `native_test.yml` → `image_test.yml`; Modify `all_test.yml`, `main_test_release.yml`, `release_and_changelog.yml`

- [ ] überall `jvm: temurin:25`, `image_test.yml` führt `docker/test-start.sh`, `testFull` gegen das Image sowie Stopp und Neustart aus
- [ ] Commit `ci: test the JVM image`

### Task 7: Doku

**Files:** Modify `README.md`, `docs/config/environment.md`, Doku zum Neustart

- [ ] Heap-Regel, neue Variable, Neustart, Umstieg von `MODE` und `-cached`
- [ ] Commit `docs: server on the JVM`

### Task 8: Abschluss

- [ ] lange Messung des fertigen Images gegen JVM und Native Image von `b699319`
- [ ] Review des ganzen Branches durch `code-reviewer`, Befunde beheben
- [ ] `testFull`, Branch pushen, PR nach `develop` als Entwurf, nicht mergen
