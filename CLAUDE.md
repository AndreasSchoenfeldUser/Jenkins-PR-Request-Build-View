# CLAUDE.md

Leitfaden für Claude Code in diesem Repository.

## Projekt

Jenkins-Plugin **Job Queue View** (`artifactId: job-queue-view`).

Das Plugin stellt einen eigenen View-Typ bereit („Pull-Request-Queue-View“, Klasse `JobQueueView`,
abgeleitet von `ListView`). In der View-Konfiguration wählt man eine Multibranch-Pipeline; der View
ist ein Abbild ihrer Pull-Request-Jobs (Branch-Head ist ein `ChangeRequestSCMHead`, also PRs von
GitHub, Bitbucket, GitLab, Gitea usw.). Normale Branches erscheinen nur, wenn ihr Name zu den
Wildcard-Mustern im Feld `branchIncludes` passt (z. B. `master release/*`, leer = keine Branches);
Tags erscheinen nie. Jobs geschlossener PRs bzw. gelöschter Branches, die die Orphaned-Item-Strategie
noch aufbewahrt (`Branch.Dead`), sind standardmäßig ausgeblendet.
Eine manuelle Job-Auswahl gibt es nicht; von `ListView` werden nur die Spalten übernommen.

Die Jobs werden nach dem Startzeitpunkt ihres letzten Builds sortiert, standardmäßig neuester zuerst.
Die Spalte „Pipeline-Status“ zeigt:

- `WAITING`, wenn der Job in der Build-Queue steht. Das gilt auch für einen `node`-Block des
  laufenden Builds, der auf einen Executor wartet (Platzhalter-Task in der Queue).
- bei laufenden Pipelines die aktuelle (innerste) Stage mit Zustand (`RUNNING`, `PAUSED` = wartet
  auf `input`, `WAITING` = wartet auf Agent oder `lock`) und Laufzeit; bei parallelen Stages alle.
- bei abgeschlossenen Pipelines die fehlgeschlagene Stage, sonst die zuletzt ausgeführte, mit
  `SUCCESS`, `FAILED`, `UNSTABLE`, `ABORTED` oder `SKIPPED`.
- Darstellung: zuerst das Zustands-Badge, dahinter Stage-Name und Laufzeit. Pro Zustand nur ein
  Badge, die Stages in diesem Zustand folgen dahinter (`JobStatus.entries()`). Ein Queue-Eintrag
  zählt als `WAITING` vor allen Stages; wartet zugleich eine Stage (z. B. `node` in der Stage),
  erscheint `WAITING` nur einmal, der Queue-Grund steht im Tooltip. Gleiche Stage-Namen in einem
  Zustand erscheinen einmal.
- darunter eine Mini-Pipeline (ähnlich Pipeline Graph View): alle bisher durchlaufenen Stages als
  farbige Punkte mit Namen, verbunden durch Linien. Parallele Zweige stehen übereinander,
  verschachtelte Stages (z. B. `Build` → `prepare-build`, `run-build`) bekommen den Namen der
  Eltern-Stage als farbige Klammer darunter. Tooltip: Name, Zustand, Dauer. Synthetische
  Declarative-Stages erscheinen nur, wenn sie fehlschlagen.

Die Spalte „Aktuelle Builds“ (`CurrentBuildsColumn`) listet alle gerade laufenden Builds eines Jobs
(auch parallele Builds desselben Jobs), neuester zuerst, mit Startzeit (heute nur Uhrzeit, sonst
Datum und Uhrzeit), Laufzeit und Build-Link; höchstens 5, der Rest als „+ n weitere“. Ohne
laufenden Build steht dort „–“. Laufende Builds werden über `Run.getPreviousBuildInProgress()`
gesucht, nicht über die ganze Build-Historie.

Die Spalten `PipelineStatusColumn`, `LastBuildStartColumn` und `CurrentBuildsColumn` lassen sich
auch in normalen List-Views hinzufügen.

## Build und Test

Voraussetzungen: ein LTS-JDK (17, 21 oder 25) und Maven 3.9.6 oder neuer.
Das Homebrew-Standard-JDK auf diesem Rechner ist Version 27, damit bricht der Spotless-Formatter ab.
Deshalb vor dem Build JDK 25 setzen:

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home

mvn clean verify              # kompilieren, Tests, SpotBugs, .hpi bauen
mvn -DskipTests package       # nur das .hpi bauen
mvn -Pdev hpi:run             # Test-Jenkins mit Demo-Multibranch auf http://localhost:8080/jenkins/
mvn -Dtest=MultibranchViewTest test
mvn spotless:apply            # Code formatieren (läuft sonst als Check im Build)
```

Das fertige Plugin liegt unter `target/job-queue-view.hpi`.

Hängen die Tests minutenlang beim Stoppen von Jenkins (`InetAddress.getLocalHost()` im Thread-Dump),
wartet Java auf die IPv6-Auflösung des Rechnernamens. Dann vor dem Build
`export JAVA_TOOL_OPTIONS=-Djava.net.preferIPv4Stack=true` setzen; das betrifft nur die Test-JVMs.

### Release

Kein Git-Repository, kein Deploy. Ein Release ist ein Build ohne `-SNAPSHOT` und ohne `-Pdev`:

```bash
mvn clean verify -Dchangelist=     # Plugin-Version = <revision> aus dem POM
```

Das `.hpi` kommt mit SHA-256-Prüfsumme nach `release/<version>/`. Danach `<revision>` im POM auf die
nächste Version setzen. Releases bisher: `1.0.0` (22.11.2026), `1.1.0` (27.11.2026, Branch-Auswahl), `1.2.0` (03.12.2026,
Spalte „Aktuelle Builds“, Badge vor der Stage, `WAITING` nur einmal), `1.2.1` (03.12.2026, Abstände in
„Aktuelle Builds“). Release Notes stehen in der
README (Abschnitt „Release Notes“), dort bei jedem Release einen Eintrag ergänzen.

### Test-Jenkins (`mvn -Pdev hpi:run`)

- Das Pipeline-Plugin (`workflow-aggregator`, inkl. Declarative und Multibranch) ist
  Test-Abhängigkeit und wird dadurch im Test-Jenkins installiert. Es steht nicht in der BOM, die
  Version ist im POM als Property `workflow-aggregator.version` gepflegt.
- Pull-Requests ohne GitHub & Co.: Das Profil `dev` legt den Mock-SCM aus dem Test-Jar von `scm-api`
  (`jenkins.scm.impl.mock.*`) in den Plugin-Classpath und gibt dessen Klassen per
  `hudson.remoting.ClassFilter` für XStream frei (JEP-200). **Nie mit `-Pdev` ein Release bauen**,
  sonst steckt der Mock-SCM im `.hpi`. Ohne `-Pdev` überspringt das Seed-Skript die Demo; eine schon
  angelegte `demo-multibranch` lässt sich dann nicht laden (Mock-Klassen fehlen).
- `lockable-resources` (groupId `org.6wind.jenkins`, Scope `test`) liefert den `lock`-Step für die Demo.
- `pipeline-graph-view` (Scope `test`) zeigt im Test-Jenkins den Stage-Graphen eines Builds
  (Build-Seite → „Stages“). Nicht in der BOM, Version als Property `pipeline-graph-view.version`;
  neuere Versionen als `1053.v9df19e6ceed2` brauchen einen neueren Jenkins-Core als 2.555.x.
- `src/dev/init.groovy.d/seed-test-jobs.groovy` wird in der Phase `initialize` nach
  `work/init.groovy.d/` kopiert und bei jedem Start ausgeführt. Es legt das Mock-Repository
  `demo-app` an (Branch `master` + 5 Pull-Requests), die Multibranch-Pipeline `demo-multibranch`
  (Jobs `master`, `CR-1` … `CR-5`) und richtet den View „Job Queue“ darauf ein. Jedes Jenkinsfile
  hat die Stages „Build“ (Sub-Stages `prepare-build`, `run-build`) und „Test“ (`prepare-test`,
  `run-test`); jede Sub-Stage `sleep` 10–20 s zufällig. `run-test` nimmt den Lock `run-test`
  innerhalb seiner `steps` (`lock('run-test') { … }`), läuft also immer nur in einem Build; die anderen zeigen dort `WAITING`. Die Stage „Deploy“ läuft nur auf
  `master` (`when { branch 'master' }`), in den PRs ist sie `SKIPPED`. Der View zeigt zusätzlich den
  Branch `master` (Muster `master`; das Skript setzt es bei jedem Start, wenn das Feld leer ist).
  Fehlt dem View die Spalte „Aktuelle Builds“, fügt das Skript sie hinter „Letzter Start“ ein.
- Der Mock-SCM hält seine Daten nur im Speicher. Das Skript legt das Repository bei jedem Start neu
  an und stößt eine Branch-Indizierung an; dadurch bauen alle Branches und PRs einmal.
- Der Built-In-Node hat 2 Executors. Bauen alle PRs gleichzeitig, zeigen die wartenden `WAITING`.
- Aus einer früheren Version liegen eventuell noch `test-pipeline-1` … `5` in `work/jobs/`. Sie
  gehören zu keiner Multibranch-Pipeline und erscheinen nicht im View.

## Aufbau

```
pom.xml                                     Parent-POM, BOM, Pipeline-Abhängigkeiten
src/main/java/io/jenkins/plugins/jobqueueview/
  JobQueueView.java                         View-Typ (extends ListView), getItems() = PR-Jobs, Sortierung
  MultibranchJobs.java                      findet PR-Jobs und passende Branch-Jobs, Wildcard-Muster
  MultibranchRenameListener.java            zieht die Konfiguration nach, wenn die Pipeline umbenannt wird
  PipelineStatusColumn.java                 Spalte WAITING / Stage + Zustand
  LastBuildStartColumn.java                 Spalte Start des letzten Builds (Sortierschlüssel)
  CurrentBuildsColumn.java                  Spalte Startzeit der laufenden Builds
  JobStatus.java                            Anzeigemodell einer Zelle: Queue-Status + Stages + Graph
  StageGraph.java                           Anzeigemodell der Mini-Pipeline: Spalten → Lanes → Stages
  PipelineStageAnalyzer.java                liest Stages aus dem Flow-Graphen
  StageInfo.java, StageState.java           Anzeigemodell einer Stage
src/main/resources/io/jenkins/plugins/jobqueueview/
  JobQueueView/main.jelly                   View-Tabs + Container für Auto-Refresh
  JobQueueView/table.jelly                  Tabelle in Sortierreihenfolge, rendert die ListView-Spalten
  JobQueueView/ajaxTable.jelly              Fragment für den Auto-Refresh (view/<name>/ajaxTable)
  JobQueueView/configure-entries.jelly      Multibranch-Auswahl, Spalten (ListView-Feld columns), Sortierung
  JobQueueView/job-queue-view.js            Auto-Refresh als Adjunct (kein Inline-JS wegen CSP)
  PipelineStatusColumn/column.jelly         Zelle, lädt pipeline-status.css als Adjunct
  StageGraph/graph.jelly                    Mini-Pipeline (it = StageGraph), bindet sich für
                                            verschachtelte Stages per st:include selbst ein
src/dev/init.groovy.d/seed-test-jobs.groovy Seed für den Test-Jenkins
src/test/java/...                           JenkinsRule-Tests (JUnit 5, @WithJenkins)
```

## Plugin-Abhängigkeiten (Manifest `Plugin-Dependencies`)

Alle Pflicht, Versionen aus der BOM. Jenkins installiert sie beim Installieren des Plugins mit
(auch beim Hochladen des `.hpi` unter *Plugins → Erweitert → Plugin hochladen*, sofern das
Update-Center erreichbar ist).

| Plugin | Wofür |
|---|---|
| `workflow-api`, `workflow-step-api`, `workflow-support` | Flow-Graph, Stages, Pause/Queue-Zustand |
| `workflow-job` | Pipeline-Jobs und -Builds (`WorkflowRun`) |
| `branch-api`, `scm-api` | Multibranch-Projekte, Erkennung von Pull-Requests |
| `workflow-multibranch` | Multibranch Pipeline; im Code nicht referenziert, aber fachlich nötig |
| `pipeline-stage-step` | `stage`-Step; ohne ihn gibt es keine Stages |

Plugins, die nur für Tests bzw. den Test-Jenkins gebraucht werden (`workflow-aggregator`,
Declarative, `input`, Mock-SCM), bleiben im Scope `test`.

## Konventionen

- Logik gehört in Java, Jelly greift nur auf Getter des Anzeigemodells zu.
- Abhängigkeiten ohne Versionsnummer eintragen, die Version kommt aus der BOM
  (Ausnahmen: `workflow-aggregator` und `pipeline-graph-view`, siehe oben).
- Stapler: ab Jenkins 2.475 `StaplerRequest2`/`StaplerResponse2`, keine veralteten Overrides.
- Kein Inline-JavaScript und keine `onclick`-Attribute in Jelly (CSP).
- Rekursion in Jelly nur per `<st:include it="..." page="..."/>`. Eine Tag-Datei
  (`/lib/...`), die sich selbst aufruft, kompiliert Stapler endlos (StackOverflowError).
- `empty` ist in JEXL ein Schlüsselwort: nicht `${x.empty}`, sondern `${x.isEmpty()}`.
- Jelly verschluckt Leerzeichen am Rand von Text mit Ausdrücken (`<span> ${x} · </span>`). Abstände
  zwischen Elementen deshalb per CSS (`display: flex; gap`), nicht per Leerzeichen.
- README-Bilder: `docs/images/job-queue-view.png` (Tabelle, doppelte Pixeldichte) und
  `docs/images/badges/*.png` (Badges, im Test-Jenkins mit dem Plugin-CSS gerendert).
- Texte über `Messages.properties` bzw. `${%key}` in Jelly; Deutsch in `*_de.properties`.
  Die Zustands-Badges (`WAITING`, `RUNNING`, …) sind bewusst unübersetzte Codes, die
  Erklärung steht lokalisiert im Tooltip.
- Interne Klassen mit `@Restricted(NoExternalUse.class)` markieren. Interne APIs anderer Plugins
  werden vom access-modifier-checker abgelehnt (z. B. `FlowExecution.getEndNode`).
- Formatierung: Spotless (Palantir). Vor dem Commit `mvn spotless:apply`.

## Fachliche Hinweise zur Pipeline-API

- Eine Stage ist der Body-Start-Node des `stage`-Steps: `StepNode` mit Funktionsname `stage` und
  `LabelAction`. Der vorangehende Node „Stage : Start“ hat kein Label. Auch die Declarative-Tags
  (`STAGE_STATUS`, `SYNTHETIC_STAGE`) hängen am Body-Start-Node.
- Laufender Build: für jeden `FlowExecution.getCurrentHeads()`-Node die innerste umschließende
  Stage suchen.
  `QueueItemAction.getNodeState(head) == QUEUED` = `node`-Block wartet auf Executor.
  `PauseAction.getCurrentPause(head).getCause()`: `Input` = `input`-Step (`PAUSED`), `Lock` =
  `lock`-Step wartet auf die Ressource (`WAITING`, aber kein Queue-Eintrag).
- Abgeschlossener Build: einmal per `DepthFirstScanner` über alle Nodes; End-Nodes über
  `BlockEndNode.getStartNode()` zuordnen. Übersprungene Declarative-Stages erkennt man am Tag
  `STAGE_STATUS=SKIPPED_*`, synthetische Stages („Declarative: Post Actions“) am Tag
  `SYNTHETIC_STAGE`; sie werden bei der Auswahl der „letzten Stage“ ignoriert.
  Das Ergebnis wird pro Build gecacht (abgeschlossene Builds ändern sich nicht).
- Mini-Pipeline: Eltern-Stage = innerste umschließende Stage. Liegt zwischen Stage und
  Eltern-Stage ein Block mit `ThreadNameAction`, ist das ein Zweig eines `parallel`-Steps; der
  nächste umschließende Block ist der `parallel`-Step selbst. Stages desselben `parallel` bilden
  eine Spalte, je Zweig eine Lane.
- Declarative taggt auch eine **abgebrochene** Stage mit `STAGE_STATUS=FAILED_AND_CONTINUED`.
  Deshalb zuerst den Fehler am End-Node prüfen (`FlowInterruptedException` → deren Result) und
  den Tag nur ohne Fehler als `FAILED` werten.
- Queue: Ein Pipeline-Job selbst steht nur kurz in der Queue (Quiet Period, `disableConcurrentBuilds`).
  Meist wartet der `node`-Block; dessen Platzhalter-Task liefert über `getOwnerTask()` den Job.

## Fachliche Hinweise zu Multibranch

- PR-Erkennung über `BranchProjectFactory.getBranch(job).getHead() instanceof ChangeRequestSCMHead`,
  nicht über den Jobnamen (`PR-12` bei GitHub, `CR-1` beim Mock-SCM). Tags: `TagSCMHead`.
- Branch-Muster werden gegen `SCMHead.getName()` geprüft (`release/1.0`), nicht gegen den Jobnamen
  (URL-kodiert `release%2F1.0`). `*` passt auf beliebige Zeichen inkl. `/`, sonst wörtlich.
- `ListView.submit` liest Job-Checkboxen, Regex und Filter aus dem Formular. Unser Formular enthält
  sie nicht, deshalb werden sie beim Speichern geleert; nur `columns` wird übernommen.
- Die Multibranch-Pipeline wird per Full Name gespeichert. `MultibranchRenameListener` passt Views
  in Jenkins und in Ordnern an (läuft als SYSTEM).
- Job-Links absolut über `${rootURL}/${job.parent.url}`: die PR-Jobs liegen nicht im Owner des Views.

## Persistenz

XStream ruft keine Konstruktoren und Feld-Initialisierer auf. Felder so wählen, dass der
Java-Default den gewünschten Default ergibt (`oldestFirst=false` = neuester zuerst,
`showClosedPullRequests=false`, `branchIncludes=null` = keine Branches, `refreshSeconds=null` = 10 Sekunden).

## Tests

- `MultibranchJobsTest`: Wildcard-Muster der Branch-Auswahl (ohne Jenkins).
- `JobStatusEntriesTest`: Gruppierung der Status-Zelle, `WAITING` nur einmal (ohne Jenkins).
- `JobStatusTest`: Status-Spalte mit einfachen Pipeline-Jobs. `MultibranchViewTest`: View mit
  `WorkflowMultiBranchProject` und `MockSCMController` (`openChangeRequest`, `closeChangeRequest`, `cloneBranch`, `createTag`);
  dauert wegen echter Indizierung rund 2 Minuten. `StageGraphTest`: Mini-Pipeline (verschachtelt,
  parallel, laufend, abgebrochen, fehlgeschlagen) und Rendering per HtmlUnit.

- Laufende Builds mit `sleep 60` bzw. `input` erzeugen, per `j.waitForMessage(...)` abwarten und
  danach mit `doStop()` beenden.
- Warten auf Agent: `node('no-such-label')`, dann auf einen Queue-Eintrag warten.
- Declarative-Skripte in Tests mehrzeilig schreiben; mehrere `stage(...) {}` auf einer Zeile
  parst Groovy anders.
