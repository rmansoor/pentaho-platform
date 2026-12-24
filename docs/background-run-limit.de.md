# Begrenzung der Hintergrund-Ausführungen pro Person

Für Administratoren. [English](background-run-limit.md)

Studio-Analysen, -Berichte und -Dashboards, die im Hintergrund laufen, teilen sich die Threads des Schedulers mit den Zeitplänen aller anderen. Das gilt für Ausführungen aus einem Zeitplan und über „Im Hintergrund ausführen“. Damit die vielen langsamen Ausführungen einer Person nicht alle Threads belegen, kann jede Person nur wenige davon gleichzeitig laufen lassen.

## Die Einstellung

In `pentaho-solutions/system/pentaho.xml`, danach den Server neu starten:

```xml
<scheduler.per-person-background-runs>2</scheduler.per-person-background-runs>
```

Der Standardwert ist 2, wenn die Einstellung fehlt oder keine positive ganze Zahl ist.

- **Gezählt werden** Studio-Analysen, -Berichte und -Dashboards. Klassische Berichte (`.prpt`), Transformationen und Jobs werden nicht gezählt.
- **Die Person** ist der Benutzer, unter dem die Ausführung läuft, also der Besitzer des Zeitplans. Administratoren werden genauso gezählt wie alle anderen.
- **Pro Server.** Gezählt werden nur die Ausführungen auf einem Server. Wenn sich mehrere Server einen Zeitplanspeicher teilen, zählt jeder Server nur die Ausführungen, die er selbst ausführt. Eine Person kann also auf jedem Server bis zur Grenze Ausführungen laufen lassen.

## Eine Ausführung über der Grenze

- Sie wartet nicht auf einem Thread des Schedulers. Sie wird als einmalige Ausführung 30 Sekunden später neu eingeplant. Ist dann noch kein Platz frei, verdoppelt sich die Wartezeit jedes Mal: 1, 2 und 4 Minuten, danach höchstens 5 Minuten.
- Sie behält ihre Parameter, das Ziel ihrer Ausgabe und ihre E-Mail.
- Auf der Seite „Zeitpläne“ steht unter **Nächster Lauf** „Wartet: Sie haben bereits 2 laufende Ausführungen“. Andere Personen sehen statt „Sie“ den Namen des Besitzers. Im Serverprotokoll steht dieselbe Zeile.
- Eine Ausführung aus einem wiederkehrenden Zeitplan entfällt, wenn der Zeitplan in der Zwischenzeit erneut gelaufen ist. Die neuere Ausführung ersetzt sie, sodass die Ausführung nicht doppelt stattfindet.
- Eine wartende Ausführung ändert den Hinweis „Letzter Lauf fehlgeschlagen“ des Zeitplans nicht.
