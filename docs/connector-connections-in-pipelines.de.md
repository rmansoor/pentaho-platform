# Connector-Verbindungen in Transformationen und Jobs

Für Administratoren und Pipeline-Autoren. [English](connector-connections-in-pipelines.md)

Connector-Verbindungen legt ein Administrator unter **Datenquellen** mit einem installierten Connector-Plugin an. Diese Seite beschreibt, wie Transformationen und Jobs sie nutzen: im Helix-Server, im PDI-Designer und auf Tray- und Carte-Workern. Eine Transformation speichert nie das Passwort oder ein anderes Geheimnis einer Verbindung, nur ihren Namen.

## Zwei Arten von Connectoren

- **JDBC-Connectoren** (zum Beispiel ein Datenbanktreiber als Connector-Plugin) erscheinen in Kettle als Datenbanktyp mit dem Namen des Connectors. Tabelleneingabe, Tabellenausgabe, SQL ausführen und die anderen Datenbankschritte nutzen sie wie jede Datenbankverbindung.
- **Native Connectoren** (ohne JDBC-Treiber, zum Beispiel eine API oder ein Dateidienst) haben zwei eigene Schritte:
  - **Connector-Eingabe** liest eine Tabelle der Verbindung. Spalten und eine Zeilengrenze sind wählbar.
  - **Connector-Ausgabe** schreibt die eingehenden Zeilen in eine Tabelle: angehängt, die Zeilen der Tabelle ersetzend oder per Upsert über Schlüsselspalten, soweit der Connector es kann. Die Zeilen gehen unverändert weiter.

## Woher ein Lauf die Verbindung bekommt

| Wo die Transformation läuft | Woher die Verbindung kommt | Wer sie nutzen dürfen muss |
|---|---|---|
| Im Helix-Server (Studio Pipelines, ein Zeitplanlauf im Server) | Die gespeicherte Verbindung des Servers | Der Benutzer, als der der Lauf läuft; bei Zeitplänen der Eigentümer |
| Im PDI-Designer, angemeldet am Helix-Repository | Der Server, gefragt als angemeldeter Benutzer | Der angemeldete Benutzer |
| Auf einem Tray- oder Carte-Worker, für einen vom Helix-Server gesendeten Lauf | Der Server, über die Laufberechtigung (siehe unten) | Der Eigentümer des Laufs |
| Anderswo | Nur eine JDBC-Verbindung: Host, Datenbank und Einstellungen aus der Datei | — |

Bei einer nativen Verbindung heißt „nutzen dürfen“: Die Verbindung ist für diesen Benutzer oder eine seiner Rollen freigegeben, **Lesen** für die Connector-Eingabe, **Schreiben** für die Connector-Ausgabe. Bei einer JDBC-Verbindung braucht der Benutzer das übliche Recht, die Verbindung zu nutzen.

## Einrichten

1. **Auf dem Server:** Das Connector-Plugin mit dem Plugin-Manager installieren. Dann die Verbindung unter **Datenquellen → Konnektorverbindungen** anlegen und für die Personen und Rollen freigeben, die sie brauchen.
2. **Im PDI-Designer und auf jedem Tray- oder Carte-Worker:**
   1. `helix-connectors-kettle-<version>-plugin.zip` in Kettles Ordner `plugins` entpacken.
   2. Den PDI-Teil des Connector-Plugins daneben installieren, in `plugins/<plugin>/connectors/<id>/`.
   3. Es muss derselbe Connector wie auf dem Server sein. In Kettles Ordner `lib` kommt nichts.
3. **Vom Kunden gelieferte Treiber** kommen in den Ordner, den `HELIX_CONNECTOR_DRIVERS` nennt (Systemeigenschaft oder Umgebungsvariable). Standard ist `connector-drivers` neben dem Plugin-Ordner, ein Ordner je Connector-ID.
4. **Schritte auf dem Server ausführen:** Nach der Standard-Ausführungsrichtlinie von Studio Pipelines darf jeder Connector-Eingabe und Connector-Ausgabe auf dem Server ausführen, wie Tabelleneingabe und Tabellenausgabe. Ein Administrator kann das auf der Seite der Ausführungsrichtlinie ändern.

In einer gespeicherten Transformation nennt ein Connector-Schritt seine Verbindung in `<connector_connection>`, nicht in `<connection>`, dem Tag, das Kettle für Datenbankverbindungen verwendet. Schritte, die vor dieser Änderung gespeichert wurden, verwenden `<connection>`. Sie werden weiterhin geladen, und beim erneuten Speichern wird das neue Tag geschrieben.

## „Für Worker nutzbar“

Jede Connector-Verbindung, JDBC oder nativ, hat den Schalter **Für Worker nutzbar**. Er ist standardmäßig an.

- **An:** Tray- und Carte-Worker und der PDI-Designer dürfen die Verbindung nutzen, für Personen, die sie nutzen dürfen.
- **Aus:** Die Verbindung funktioniert nur im Server. Auf einem Worker oder im Designer bricht der Schritt mit *the connection … is kept on the server* ab.

Wer den Schalter umlegt, muss die Geheimnisse der Verbindung nicht neu eingeben.

Pipelines auf Workern können mit einer Verbindung Daten ändern. Für echten Nur-Lese-Zugriff der Verbindung ein Nur-Lese-Konto an der Quelle geben.

## Läufe auf Workern: Laufberechtigungen

Gibt der Server einen Lauf an einen Worker, bekommt der Lauf eine oder zwei **Laufberechtigungen** (Grants). Damit fragt der Worker den Server, als Eigentümer des Laufs, nach den Verbindungen dieses Laufs:

- `HELIX_RUN_GRANT` gilt für Connector-Verbindungen (JDBC und nativ). Ein Lauf bekommt ihn nur, wenn seine Pipelines eine nutzen.
- `HELIX_RUN_GRANT_VFS` gilt für VFS-Verbindungen (`vfsc://`). Ein Lauf bekommt ihn nur, wenn seine Pipelines eine nutzen.

Jede Laufberechtigung:

- gilt nur für die Verbindungen, die die Pipelines des Laufs nennen. Nennt eine Pipeline eine Verbindung über eine Variable, entscheidet der Server, wenn der Lauf danach fragt;
- kann nur einmal gebunden werden. Danach wird jeder Aufruf mit einem Schlüssel signiert, den der Worker für diesen Lauf erzeugt hat;
- steht nie im Protokoll des Laufs, in seinem Verlauf, in seinem gespeicherten XML oder im Auftrag des Worker-Dienstes;
- endet mit dem Lauf, wie auch immer er endet. **Ein Neustart des Helix-Servers beendet alle Laufberechtigungen,** laufende Läufe verlieren dann den Zugriff auf ihre Verbindungen.

Der Worker muss die Adresse des Servers erreichen (`HELIX_SERVER_URL`, die der Lauf mitbringt). Für die Laufberechtigungen braucht der Worker sonst nichts, aber er muss bereits Läufe des Servers annehmen:

- **Tray** kennt den Server als eigenen Einreicher, mit eigenem Einreich-Token, und kennt die Adresse, von der Worker die Läufe holen:
  ```properties
  tray.submitters.helix=<token>
  tray.server-runs.servers.helix=https://helix.example.com/pentaho
  ```
  Die Einstellungen von Studio Pipelines verwenden dieses Token. Die Adresse muss die vollständige URL des Servers sein, dieselbe wie in `server.properties`.
- **Der Carte-Worker** nimmt nur Läufe des Servers an (`TRAY_SERVER_RUNS_ONLY=Y`) und nennt dieselbe Adresse in `TRAY_PENTAHO_SERVERS`. Die Adresse muss https sein oder auf dem Rechner des Workers liegen.
- **Ein Administrator gibt den Worker in Tray frei.** Dazu den Fingerabdruck, den der Worker in sein Log schreibt, mit dem in Tray vergleichen und dann freigeben.
- **Wer ausführen darf:** Jeder mit dem Recht Ausführen kann eine Pipeline auf einem Worker ausführen. Der Lauf handelt als diese Person, mit den für sie freigegebenen Verbindungen. Schritte, die Code oder Befehle ausführen, laufen auf Workern nur für Administratoren oder in einem Zeitplan, den ein Administrator freigegeben hat. Connector-Eingabe und Connector-Ausgabe gehören nicht zu diesen Schritten.

## Kettles eigene Datenbanktypen im Server

Im Helix-Server bekommen einige der eingebauten Datenbanktypen von Kettle ihren Treiber aus einem Connector-Plugin statt aus einem Treiber in der Webanwendung: PostgreSQL und Greenplum aus dem Connector `postgresql`, SQLite aus `sqlite`, MySQL aus `mysql` und so weiter. Transformationen ändern sich nicht: Eine Verbindung vom Typ PostgreSQL, ob auf dem Server gespeichert oder in der Datei definiert, behält ihren Typ und ihre Einstellungen. Beim Start nennt das Server-Log die betroffenen Typen:

```
Built-in types served by connectors: SQLITE -> sqlite, POSTGRESQL -> postgresql, GREENPLUM -> greenplum
```

Ist der Connector für einen Typ nicht installiert, scheitern Schritte mit einer solchen Verbindung mit *The connection X is of type MYSQL, which the connector mysql replaces on this server; install it (Administration > Plugins)*. Installieren Sie den Connector oder führen Sie die Transformation dort aus, wo sie einen eigenen Treiber hat.

Bekannte Probleme (Live-Prüfung vom 31.12.2026):

- Der Schritt **PostgreSQL-Massenlader** (Bulk Loader) scheitert im Server mit einer `ClassCastException` (`PGConnection`), wenn PostgreSQL aus dem Connector kommt (CWBA-1446). Nutzen Sie die Tabellenausgabe oder führen Sie die Transformation auf einem Worker aus.
- Nachdem ein Administrator unter **Datenquellen** eine Verbindung gelöscht hat, scheitert das Speichern einer Transformation mit einer gleichnamigen Verbindung (500), bis der Server neu startet (CWBA-1447). Geben Sie der Verbindung einen neuen Namen oder starten Sie neu.

## Wenn etwas nicht klappt

| Meldung | Bedeutung | Was tun |
|---|---|---|
| *There is no connector connection named X that you can use for reading/writing* | Die Verbindung gibt es nicht, oder sie ist für den Benutzer (oder den Eigentümer des Laufs) nicht mit diesem Zugriff freigegeben | Die Verbindung zum Lesen oder Schreiben freigeben oder den Namen prüfen |
| *the connection … is kept on the server* | Der Schalter **Für Worker nutzbar** der Verbindung ist aus | Ihn einschalten oder die Pipeline im Server ausführen |
| *The connector connection X needs a Helix server* | Der Schritt läuft außerhalb des Servers, aber es gibt weder eine Laufberechtigung noch ein angemeldetes Repository | Aus dem Helix-Server starten oder im Designer am Helix-Repository anmelden |
| *The connection X is of type T, which the connector Y replaces on this server* | Kettles eingebauter Typ T kommt in diesem Server aus dem Connector Y, und Y ist nicht installiert | Den Connector Y installieren (Administration > Plugins) |
| *The connector Y of the connection X isn't installed here*, oder der Datenbanktyp fehlt | Der PDI-Teil des Connector-Plugins ist dort nicht installiert | Ihn neben `helix-connectors-kettle` installieren |
| Läufe scheitern direkt nach einem Serverneustart | Ihre Laufberechtigungen endeten mit dem Neustart | Sie erneut starten |
| *Tray doesn't take runs from this server* (im Eintrag des Zeitplans) | Tray hat kein `tray.server-runs.servers.<name>` für das Token, das Studio Pipelines verwendet | Dem Server in Tray einen Einreicher und eine Adresse geben und dessen Token verwenden |
| Der Lauf wartet in Tray: *takes no runs of the Pentaho Server* | Kein Worker nimmt Läufe des Servers an, oder keiner ist freigegeben | Auf dem Worker `TRAY_SERVER_RUNS_ONLY=Y` setzen und ihn in Tray freigeben |
| Worker-Log: *the package names a server this worker isn't set up for* | Die Adresse des Servers in Tray weicht von `TRAY_PENTAHO_SERVERS` des Workers ab (etwa `localhost` gegenüber `127.0.0.1`) | In beiden die vollständige URL des Servers verwenden |
