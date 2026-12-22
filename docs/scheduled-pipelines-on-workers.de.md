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
