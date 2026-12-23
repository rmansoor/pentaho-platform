# Transformationen und Jobs auf Workern

Für Administratoren. [English](scheduled-pipelines-on-workers.md)

Zeitpläne, „Im Hintergrund ausführen“, „Ausführen“ bei einer Datei, Action Sequences, Spoon und der Pipeline-Designer können Transformationen und Jobs an Worker übergeben, statt sie im Pentaho-Server auszuführen. Ein Schalter entscheidet: **Dürfen Pipelines in diesem Server laufen?**

## Der Schalter

- **Nicht erlaubt** (die Vorgabe): Pipelines laufen nur auf Workern. Der Server bringt Tray und einen eigenen Worker mit. Gibt es keinen Dienst für Worker, wird ein Lauf abgelehnt und nennt den Grund. Er läuft nie stattdessen im Server.
- **Erlaubt**: Pipelines dürfen im Server laufen, wie in früheren Versionen. Jeder Lauf im Server steht im Log und im Audit des Servers, mit dem, der ihn gestartet hat, der Datei und dem Weg, auf dem er gestartet wurde.

Ein Administrator ändert ihn auf der Tray-Seite oder mit `PUT /pentaho/api/pipeline-runs/server-runs` und `{"allowed": true}` oder `{"allowed": false}`. Dafür braucht er „Sicherheit verwalten“. Die Änderung gilt sofort, ohne Neustart. Jede Änderung steht im Log und im Audit des Servers, mit altem und neuem Wert. Die Wahl liegt in `pentaho-solutions/system/pipelines/server-runs.properties`, die nur das Konto des Servers lesen kann.

Ohne diese Wahl entscheidet `pentaho.xml`. Ein neuer Server wird so ausgeliefert:

```xml
<pipelines>
  <server-runs>false</server-runs>
  <overlapping-schedule-runs>false</overlapping-schedule-runs>
</pipelines>
```

### Beim Update

- **Bestehende Server ohne gespeicherte Wahl führen keine Pipelines mehr im Server aus.** Ein aktualisierter Server behält seine alte `pentaho.xml`, in der `server-runs` fehlt. Hat kein Administrator auf der Tray-Seite eine Wahl gespeichert, gehen seine Zeitpläne, „Ausführen“, Action Sequences, Spoon-Läufe und Läufe aus dem Designer jetzt an Worker. Der Server sagt das bei jedem Start im Log, und die Tray-Seite zeigt einen Hinweis, bis ein Administrator wählt. Öffnen Sie nach dem Update die Tray-Seite und prüfen Sie, dass ein Worker verbunden ist. Sind Sie noch nicht so weit, wählen Sie dort „In diesem Server und auf Workern“ oder setzen Sie `<server-runs>true</server-runs>` in `pentaho.xml`.
- **`use-run-service` aus einer früheren Version** wird weiter gelesen, solange `server-runs` fehlt: `true` heißt dort „nicht erlaubt“. `false`, wie frühere Versionen es auslieferten, entscheidet nichts; dann gilt die Vorgabe.
- **Was sich mit „nicht erlaubt“ ändert:**
  - Wer Action Sequences ausführt, die eine gespeicherte Transformation oder einen Job starten, braucht das Recht, Pipelines auszuführen (Ausführen).
  - Alte Links auf eine .ktr oder .kjb fragen, bevor sie etwas ausführen.
  - Eine Ausführungskonfiguration in Spoon, die an den eigenen Carte dieses Servers sendet, darf keine Ressourcen mitschicken.

Schalten Sie auf „erlaubt“, laufen neue Läufe im Server, wie in früheren Versionen. Läufe, die schon auf Workern sind, gehen weiter, und man kann sie weiterhin sehen und anhalten.

### Was in jedem Fall im Server bleibt

Einige Funktionen führen eine Transformation im Speicher aus, um Zeilen zu lesen; das sind keine Pipeline-Läufe: CDA-Joins, CSV-Metadatenmodelle und der Datenquellen-Assistent. Auch die eigenen Statistik-Jobs des Servers bleiben im Server. Ebenso Berichte und CDA-Dateien, die eine .ktr ausführen.

## „Ausführen“ bei einer Datei

- **Eine Transformation oder einen Job zu öffnen, führt sie nicht mehr aus.** Die Seite zeigt die Datei und die Werte, die ein Link setzt, und führt sie erst aus, wenn Sie **Ausführen** drücken.
- **Sie können die Seite verlassen oder neu laden.** Der Lauf geht weiter, und die Adresse der Seite zeigt denselben Lauf wieder.
- **Wer einen Lauf sieht:** wer ihn gestartet hat, und Administratoren. Dieselben Personen können ihn anhalten und sein Protokoll lesen.
- **Das Protokoll** wird nur geladen, wenn jemand es öffnet oder aktualisiert. Der Server hält jedes Lesen im Audit fest, auch durch Administratoren.

## Was sich für einen Zeitplan ändert

- **Letzter Lauf** ist wie bisher die Zeit, zu der der Zeitplan den Lauf gestartet hat. Der Lauf kann noch warten oder laufen.
- **Ein Lauf, der fehlschlägt oder nicht starten kann,** hinterlässt beim Zeitplan einen Hinweis für den Besitzer, mit Grund, Zeit und Lauf-ID. Der nächste Lauf, der gut endet, entfernt ihn. Das Ende jedes Laufs steht auch im Protokoll und im Audit des Servers.
- **Der nächste Termin kommt, während ein Lauf noch nicht beendet ist:** Dieser Lauf wird übersprungen, und der Zeitplan geht weiter. Der Besitzer sieht einen Hinweis. Mit `overlapping-schedule-runs` auf `true` startet er trotzdem.
- **Ein Lauf, der zu lange auf einen Worker gewartet hat,** ist beendet. Der nächste Termin läuft wieder.

## Parameter und Variablen

Eine Transformation oder ein Job bekommt die Parameter und Variablen, die im Zeitplan gesetzt sind, wie im Server auch.

- **Eine Variable, die die Datei verwendet und der Zeitplan nicht setzt, ist leer.** Das gilt auch für Namen wie `jobName` und `scheduledFireTime`: Der Zeitplan füllt sie nicht.
- **Braucht eine Datei ihren Tag, Namen oder Ordner,** setzen Sie sie als Parameter des Zeitplans, oder lassen Sie die Datei den Tag selbst bestimmen. Ein Worker kann in einer anderen Zeitzone stehen als der Server. Legen Sie die Zeitzone in der Datei fest, wenn es auf den Tag ankommt.
- **In einem Skript** liefern `getVariable("jobName")` und `getVariable("jcrOutputPath")` den Namen des Zeitplans und seinen Ausgabeordner, wenn die Datei sie nicht auch als `${...}` verwendet. Der Ordner liegt im **Pentaho-Repository**, nicht auf der Festplatte des Workers.
- **Auf Workern nicht mehr vorhanden:** Werte, die die Zeitplanung für sich selbst hinzufügt, etwa `startTime` (wann der Zeitplan gespeichert wurde) und die Adressen für die E-Mail des Zeitplans.

## E-Mails bei Fehlern

Ist `scheduler.failure.email.enabled` in `pentaho.xml` an, senden fehlgeschlagene Läufe auf Workern dieselbe E-Mail wie bisher: den Grund in Worten und die Lauf-ID.

- **Wer sie bekommt:** die Empfänger, die der Zeitplan in diesem Moment hat, und die Administratoren aus `scheduler_failure_email.properties`.
- **Gespeicherte Adressen:** Ein einmaliger Zeitplan ist schon weg, wenn sein Lauf endet. Deshalb hält der Server Empfänger in `system/pipelines/failure-email-recipients.json` fest, lesbar nur für das Konto des Servers. Sie werden gelöscht, wenn das Ende des Laufs aufgezeichnet ist, spätestens nach 30 Tagen, und wenn die Fehler-E-Mails ausgeschaltet werden (beim nächsten Neustart oder Lauf).
- **Mehrere Server in einem Cluster:** Zeichnet ein anderer Server das Ende eines solchen einmaligen Laufs auf, bekommen nur die Administratoren die E-Mail.

## Für andere Programme

Läufe haben eine eigene Adresse, `/pentaho/api/pipeline-runs`. Melden Sie sich an wie bei jeder anderen Adresse des Servers, und senden Sie ändernde Anfragen als `application/json`.

| Anfrage | Was sie tut |
|---|---|
| `GET /status` | Ob Dateien hier auf Workern laufen und ob ein Lauf jetzt angenommen würde |
| `POST /` | Führt eine gespeicherte Datei aus: `{"path": "/public/etl/Load.ktr", "parameters": {"YEAR": "2026"}, "requestId": "load-2026-12-21"}` |
| `GET /{id}` | Wie es dem Lauf geht |
| `GET /{id}/log?lines=500` | Die letzten Zeilen seines Protokolls, als Text |
| `POST /{id}/stop` | Hält ihn an. Senden Sie `{}` |

- **Weitere Felder für `POST /`:** `variables`, `arguments`, `logLevel`, `safeMode`, `gatherMetrics`, `startEntry` (Jobs). Ein Feld, das der Server nicht kennt, wird abgelehnt.
- **`requestId`:** Bekommen Sie keine Antwort, senden Sie dieselbe Anfrage mit derselben ID noch einmal. Sie erhalten den ersten Lauf statt eines zweiten. Dieselbe ID mit einer anderen Datei oder anderen Werten wird abgelehnt.
- **Ablehnungen** haben einen `code` und eine `message`. 503 heißt: Das Ausführen auf Workern ist ausgeschaltet, nicht eingerichtet oder gerade nicht erreichbar.

## Wenn Sie das auf einem bestehenden Server einschalten

- **Links und Lesezeichen** auf `/pentaho/api/repos/<Datei>/viewer` führten eine Transformation oder einen Job aus, sobald man sie öffnete. Jetzt führen sie zu deren Seite, die erst fragt.
- **Skripte, die so einen Link aufriefen,** um eine Datei auszuführen, müssen `POST /pentaho/api/pipeline-runs` verwenden.
- **Werte, die die Zeitplanung für sich selbst hinzufügt,** gibt es auf Workern nicht: siehe „Parameter und Variablen“.
