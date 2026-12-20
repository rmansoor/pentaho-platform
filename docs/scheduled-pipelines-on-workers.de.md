# Geplante Transformationen und Jobs auf Workern

Für Administratoren. [English](scheduled-pipelines-on-workers.md)

Zeitpläne können ihre Transformationen und Jobs an Worker übergeben, statt sie im Pentaho-Server auszuführen. Das ist aus, bis Sie es einschalten. „Im Hintergrund ausführen“ funktioniert genauso.

## Einschalten

In `pentaho-solutions/system/pentaho.xml`, danach den Server neu starten:

```xml
<pipelines>
  <use-run-service>true</use-run-service>
  <overlapping-schedule-runs>false</overlapping-schedule-runs>
</pipelines>
```

Gibt es keinen Dienst für Worker, schlägt der Lauf des Zeitplans fehl und nennt den Grund. Er läuft nie stattdessen im Server.

## Was sich für einen Zeitplan ändert

- **Letzter Lauf** ist wie bisher die Zeit, zu der der Zeitplan den Lauf gestartet hat. Der Lauf kann noch warten oder laufen.
- **Ein Lauf, der fehlschlägt oder nicht starten kann,** hinterlässt beim Zeitplan einen Hinweis für den Besitzer, mit Grund, Zeit und Lauf-ID. Der nächste Lauf, der gut endet, entfernt ihn. Das Ende jedes Laufs steht auch im Protokoll und im Audit des Servers.
- **Der nächste Termin kommt, während ein Lauf noch nicht beendet ist:** Dieser Lauf wird übersprungen, und der Zeitplan geht weiter. Der Besitzer sieht einen Hinweis. Mit `overlapping-schedule-runs` auf `true` startet er trotzdem.
- **Ein Lauf, der zu lange auf einen Worker gewartet hat,** ist beendet. Der nächste Termin läuft wieder.

## Variablen, die ein Zeitplan anbietet

Eine Transformation oder ein Job bekommt die Parameter und Variablen aus dem Zeitplan und diese drei:

| Variable | Inhalt |
|---|---|
| `scheduledFireTime` | Wann der Lauf fällig war, auch wenn er später begann. Ein Text wie `Sun Dec 20 06:00:00 EST 2026` in der Zeitzone des **Servers**, die der Text nennt |
| `jobName` | Der Name des Zeitplans |
| `jcrOutputPath` | Der Ausgabeordner des Zeitplans, falls er einen hat. Das ist ein Ordner im **Pentaho-Repository**, nicht auf der Festplatte des Workers |

- **Ein Worker kann in einer anderen Zeitzone stehen.** Um aus `scheduledFireTime` einen Tag zu bestimmen, lesen Sie den Text mit seiner Zeitzone (Format `EEE MMM dd HH:mm:ss zzz yyyy`, Sprache Englisch), nicht nur das Datum.
- **Deklariert die Datei einen Parameter mit einem dieser Namen,** gilt der Parameter der Datei.
- **Setzt der Zeitplan einen Wert mit einem dieser Namen,** ersetzt er `jobName` und `jcrOutputPath`, aber nicht `scheduledFireTime`.
- **Auf Workern nicht angeboten:** andere Werte der Zeitplanung, die eine Transformation im Server lesen konnte, etwa `startTime` und `timezone`. Braucht eine Datei sie, setzen Sie sie als Parameter des Zeitplans.

## E-Mails bei Fehlern

Ist `scheduler.failure.email.enabled` in `pentaho.xml` an, senden fehlgeschlagene Läufe auf Workern dieselbe E-Mail wie bisher: den Grund in Worten und die Lauf-ID.

- **Wer sie bekommt:** die Empfänger, die der Zeitplan in diesem Moment hat, und die Administratoren aus `scheduler_failure_email.properties`.
- **Gespeicherte Adressen:** Ein einmaliger Zeitplan ist schon weg, wenn sein Lauf endet. Deshalb hält der Server Empfänger in `system/pipelines/failure-email-recipients.json` fest, lesbar nur für das Konto des Servers. Sie werden gelöscht, wenn das Ende des Laufs aufgezeichnet ist, spätestens nach 30 Tagen, und wenn die Fehler-E-Mails ausgeschaltet werden (beim nächsten Neustart oder Lauf).
- **Mehrere Server in einem Cluster:** Zeichnet ein anderer Server das Ende eines solchen einmaligen Laufs auf, bekommen nur die Administratoren die E-Mail.
