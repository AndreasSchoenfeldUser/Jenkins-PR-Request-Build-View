# Job Queue View

Jenkins-Plugin mit einem eigenen View-Typ, der die Pull-Request-Jobs einer Multibranch-Pipeline
auflistet, auf Wunsch zusammen mit ausgewählten Branches wie `master`. Für jeden Job zeigt der View, ob sein Build in der Queue wartet, in welcher
Stage er gerade steht oder woran er gescheitert ist. Eine kleine Stage-Grafik pro Zeile zeigt den
bisherigen Verlauf des Builds.

![Pull-Request-Queue-View mit wartenden, laufenden und fertigen Builds, dazu der Branch master](docs/images/job-queue-view.png)

Der View ist für Teams gedacht, die viele Pull-Requests parallel bauen und auf einen Blick sehen
wollen, welche Builds laufen, welche auf einen Agent oder eine gesperrte Ressource warten und
welche fertig sind.

## Funktionen

- **Pull-Requests einer Multibranch-Pipeline:** In der Konfiguration wählt man eine
  Multibranch-Pipeline. Der View zeigt alle ihre Jobs, deren Branch ein Pull-Request ist (GitHub,
  Bitbucket, GitLab, Gitea und jede andere SCM-Quelle, die Change-Requests liefert). Neue
  Pull-Requests tauchen nach der nächsten Branch-Indizierung automatisch auf, eine manuelle
  Job-Auswahl gibt es nicht.
- **Ausgewählte Branches:** Über Wildcard-Muster kommen auch normale Branches in den View, z. B.
  `master` oder `main release/*`. Ohne Muster zeigt der View nur Pull-Requests. Tags erscheinen
  nie.
- **Geschlossene Pull-Requests und gelöschte Branches:** Jobs, die Jenkins wegen der
  Orphaned-Item-Strategie noch aufbewahrt, sind ausgeblendet. Per Checkbox lassen sie sich
  einblenden.
- **Sortierung nach Build-Start:** Die Jobs stehen in der Reihenfolge, in der ihr letzter Build
  gestartet wurde, standardmäßig der neueste oben. Jobs ohne Build stehen immer am Ende.
- **Aktuelle Builds:** Eine Spalte zeigt, wann die gerade laufenden Builds gestartet wurden und
  wie lange sie schon laufen. Laufen mehrere Builds desselben Jobs gleichzeitig, stehen alle
  untereinander.
- **Pipeline-Status:** Eine eigene Spalte zeigt den Zustand des Builds und die betroffene Stage
  (siehe unten).
- **Mini-Pipeline:** Unter dem Status stehen alle bisher durchlaufenen Stages als farbige Punkte.
- **Automatische Aktualisierung:** Die Tabelle lädt sich alle 10 Sekunden neu, ohne die Seite neu
  zu laden. Das Intervall ist einstellbar, `0` schaltet die Aktualisierung ab.
- **Umbenennen:** Wird die Multibranch-Pipeline umbenannt oder verschoben, passt das Plugin die
  Konfiguration der Views an, auch in Ordnern.

## Voraussetzungen

- Jenkins 2.555.3 oder neuer
- Pipeline-Jobs mit Multibranch (Plugin `workflow-multibranch`) und eine SCM-Quelle, die
  Pull-Requests erkennt, z. B. GitHub Branch Source oder Bitbucket Branch Source

Die benötigten Pipeline-Plugins (`workflow-api`, `workflow-job`, `workflow-support`,
`workflow-step-api`, `workflow-multibranch`, `branch-api`, `scm-api`, `pipeline-stage-step`)
sind als Abhängigkeiten eingetragen und werden mitinstalliert.

## Installation

1. Unter *Jenkins verwalten → Plugins → Erweiterte Einstellungen → Plugin hochladen* die Datei
   `job-queue-view-<version>.hpi` auswählen. Fertige Releases liegen unter `release/<version>/`,
   zusammen mit einer SHA-256-Prüfsumme.
2. Jenkins neu starten, falls er danach fragt.

Fehlende Abhängigkeiten lädt Jenkins aus dem Update-Center nach. Ist es nicht erreichbar, müssen
sie vorher von Hand installiert werden.

## Einrichtung

1. Auf der Startseite (oder in einem Ordner) über das Plus neben den View-Tabs einen neuen View
   anlegen und als Typ **Pull-Request-Queue-View** wählen.
2. In der Konfiguration die **Multibranch-Pipeline** auswählen. Die Liste enthält alle
   Multibranch-Pipelines, die der angemeldete Benutzer lesen darf.
3. Optional einstellen:
   - *Auch diese Branches anzeigen*: Branch-Namen durch Leerzeichen getrennt, `*` steht für
     beliebige Zeichen (auch `/`), Groß- und Kleinschreibung zählt. Beispiele: `master`,
     `main release/*`, `*` für alle Branches. Leer = nur Pull-Requests.
   - *Auch geschlossene Pull-Requests und gelöschte Branches anzeigen, die noch aufbewahrt werden*
   - *Spalten*: hinzufügen, entfernen und umsortieren wie bei einem normalen List View
   - *Ältesten Build-Start zuerst* kehrt die Sortierung um
   - *Aktualisierungsintervall in Sekunden* (Standard 10, `0` = aus)

<img src="docs/images/configure.png" alt="Konfiguration des Views" width="600">

Ein neuer View hat diese Spalten: Status, Wetter, Name, Start des letzten Builds, Aktuelle Builds,
Pipeline-Status, Dauer des letzten Builds und Build-Button.

## Die Spalte „Aktuelle Builds“

Die Spalte listet die Builds, die gerade laufen, der neueste oben. Pro Build steht dort die
Startzeit, bei Builds von heute nur die Uhrzeit, sonst Datum und Uhrzeit. Dahinter folgen die
Laufzeit und ein Link auf den Build (z. B. `#17`). Der Tooltip
zeigt Datum und Uhrzeit vollständig. Es werden höchstens fünf Builds angezeigt, weitere als
„+ n weitere“. Läuft kein Build, steht dort „–“. Ein Job, der nur in der Queue wartet, hat noch
keinen Build; das zeigt die Spalte „Pipeline-Status“ mit `WAITING`.

Anders als „Start des letzten Builds“ bleibt die Spalte leer, sobald der Build fertig ist.

## Die Spalte „Pipeline-Status“

Die Spalte zeigt vorn ein Zustands-Badge, dahinter den Namen der Stage und, bei laufenden Builds,
deren Laufzeit, z. B. `WAITING run-test`. Der Tooltip erklärt den Zustand in der eingestellten
Sprache. Jeder Zustand erscheint nur einmal: Laufen zwei parallele Stages, steht `RUNNING` einmal
mit beiden Namen dahinter. Steht der Job in der Queue und wartet zugleich eine Stage (z. B. ein
`node`-Block innerhalb der Stage), zeigt die Zelle `WAITING` ebenfalls nur einmal; der Tooltip
nennt dann den Grund aus der Queue.

| Badge | Bedeutung |
|---|---|
| <img src="docs/images/badges/waiting.png" alt="WAITING" height="22"> | Der Job steht in der Build-Queue, ein `node`-Block wartet auf einen Executor oder ein `lock`-Step wartet auf eine gesperrte Ressource |
| <img src="docs/images/badges/running.png" alt="RUNNING" height="22"> | Die Stage läuft |
| <img src="docs/images/badges/paused.png" alt="PAUSED" height="22"> | Die Stage wartet auf eine Eingabe (`input`-Step) |
| <img src="docs/images/badges/success.png" alt="SUCCESS" height="22"> | Der Build ist erfolgreich abgeschlossen |
| <img src="docs/images/badges/unstable.png" alt="UNSTABLE" height="22"> | Der Build ist instabil |
| <img src="docs/images/badges/failed.png" alt="FAILED" height="22"> | Die Stage ist fehlgeschlagen |
| <img src="docs/images/badges/aborted.png" alt="ABORTED" height="22"> | Der Build wurde abgebrochen |
| <img src="docs/images/badges/skipped.png" alt="SKIPPED" height="22"> | Die Stage wurde übersprungen (Declarative `when`) |

Welche Stage angezeigt wird, hängt vom Zustand des Builds ab:

- **Wartend:** `WAITING`, auch wenn der Build schon läuft und nur ein `node`-Block auf einen
  Agent wartet. Der Tooltip nennt die Wartezeit.
- **Laufend:** die aktuelle, innerste Stage. Bei verschachtelten Stages also `run-build` statt
  `Build`. Laufen Stages parallel, stehen sie gemeinsam hinter einem Badge.
- **Abgeschlossen:** die fehlgeschlagene Stage, sonst die zuletzt ausgeführte.

## Mini-Pipeline

Unter dem Status zeichnet die Spalte den Verlauf des Builds, ähnlich wie das Plugin Pipeline Graph
View, nur kleiner. Im Bild oben läuft `master` gerade in `run-test`: die Sub-Stages von „Build“
sind grün, die Klammer „Test“ ist blau, weil die Stage noch läuft. CR-2 wartet in `run-test` auf
den Lock (violett), CR-3 und CR-4 warten auf einen Executor. Bei CR-1 und CR-5 ist der Build
fertig; die Stage „Deploy“ läuft nur auf `master` und ist bei den Pull-Requests als übersprungen
markiert.

- Jede bisher durchlaufene Stage ist ein farbiger Punkt mit ihrem Namen, die Punkte sind durch
  Linien verbunden. Die Farbe entspricht dem Zustand der Stage.
- Zweige eines `parallel`-Steps stehen übereinander.
- Verschachtelte Stages (z. B. `Build` mit `prepare-build` und `run-build`) stehen nebeneinander,
  darunter fasst eine farbige Klammer sie unter dem Namen der Eltern-Stage zusammen.
- Der Tooltip eines Punktes zeigt Name, Zustand und Dauer.
- Stages, die Declarative selbst anlegt (z. B. „Declarative: Post Actions“), erscheinen nur,
  wenn sie fehlschlagen.

## Spalten in anderen Views

Die Spalten **Pipeline-Status (Queue / Stage)**, **Start des letzten Builds** und
**Aktuelle Builds (Startzeit)** lassen sich auch in normalen List Views hinzufügen (View konfigurieren → Spalte hinzufügen). Sie funktionieren dort
mit jedem Pipeline-Job, nicht nur mit Pull-Requests.

## Bauen aus dem Quellcode

Benötigt wird ein LTS-JDK (17, 21 oder 25) und Maven 3.9.6 oder neuer.

```bash
mvn clean verify              # kompilieren, testen, .hpi bauen
mvn -DskipTests package       # nur das .hpi bauen
mvn spotless:apply            # Code formatieren
```

Das Plugin liegt danach unter `target/job-queue-view.hpi`. Für ein Release ohne `-SNAPSHOT`:

```bash
mvn clean verify -Dchangelist=
```

### Test-Jenkins

```bash
mvn -Pdev hpi:run
```

startet einen Jenkins unter <http://localhost:8080/jenkins/>. Ein Seed-Skript legt dort ein
Mock-Repository mit dem Branch `master` und fünf Pull-Requests an, dazu die Multibranch-Pipeline
`demo-multibranch` und den View „Job Queue“, der neben den Pull-Requests auch den Branch `master`
zeigt. Die Builds haben die Stages „Build“ und „Test“ mit je zwei Sub-Stages, dazu die Stage
„Deploy“, die nur auf `master` läuft; in der Mini-Pipeline der Pull-Requests erscheint sie als
übersprungen. Weil der Built-In-Node nur zwei Executors hat und `run-test` innerhalb seiner
`steps` eine gesperrte Ressource belegt (`lock`), sieht man dort alle Zustände von `WAITING` bis `SUCCESS`.

Das Profil `dev` packt den Mock-SCM in den Plugin-Classpath. Ein Release darf deshalb nie mit
`-Pdev` gebaut werden.

## Release Notes

Die fertigen Plugin-Dateien liegen unter `release/<version>/`, jeweils mit SHA-256-Prüfsumme.

### 1.2.1 (03.12.2026)

- Spalte **Aktuelle Builds**: Zwischen Startzeit, Laufzeit und Build-Nummer fehlten die
  Leerzeichen („19:37:44(seit 41 Sekunden) ·#23“). Die Abstände stimmen jetzt.
- README: neuer Screenshot, die Badges in der Tabelle zur Spalte *Pipeline-Status* erscheinen in
  den Farben aus Jenkins.

### 1.2.0 (03.12.2026)

- Neue Spalte **Aktuelle Builds (Startzeit)**: zeigt alle Builds eines Jobs, die gerade laufen,
  mit Startzeit, Laufzeit und Link auf den Build. Laufen mehrere Builds desselben Jobs
  gleichzeitig, stehen sie untereinander (höchstens fünf, der Rest als „+ n weitere“). Neue Views
  haben die Spalte automatisch, in bestehenden Views und normalen List Views lässt sie sich über
  *Spalte hinzufügen* ergänzen.
- Spalte **Pipeline-Status**: Das Zustands-Badge steht jetzt vor dem Stage-Namen
  (`WAITING run-test` statt `run-test WAITING`).
- Jeder Zustand erscheint in der Zelle nur noch einmal. Wartet ein Build in der Queue und zugleich
  eine Stage, etwa weil ein `node`-Block innerhalb der Stage auf einen Agent wartet, steht
  `WAITING` nicht mehr doppelt da. Der Tooltip nennt den Grund aus der Queue. Parallele Stages im
  selben Zustand teilen sich ein Badge.
- Test-Jenkins: Die Demo-Pipeline nimmt den Lock `run-test` innerhalb der `steps`.

### 1.1.0 (27.11.2026)

- Neben den Pull-Requests kann der View auch normale Branches zeigen. Im neuen Feld *Auch diese
  Branches anzeigen* stehen Branch-Namen mit Wildcards, z. B. `master` oder `main release/*`.
  Leer bedeutet wie bisher: nur Pull-Requests. Tags erscheinen nie.
- Die Checkbox für geschlossene Pull-Requests blendet auch gelöschte Branches ein, die Jenkins
  noch aufbewahrt.
- Test-Jenkins: Der View zeigt zusätzlich `master`, die Stage „Deploy“ läuft nur dort.

### 1.0.0 (22.11.2026)

- Erstes Release: View-Typ *Pull-Request-Queue-View* mit den Pull-Request-Jobs einer
  Multibranch-Pipeline, sortiert nach dem Start des letzten Builds.
- Spalte *Pipeline-Status* mit Queue-Status, aktueller bzw. letzter Stage und Mini-Pipeline.
- Spalte *Start des letzten Builds*, automatische Aktualisierung der Tabelle, Anpassung der
  Konfiguration beim Umbenennen der Multibranch-Pipeline.

## Lizenz

MIT
