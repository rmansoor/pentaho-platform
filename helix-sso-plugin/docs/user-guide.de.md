# Mit Single Sign-on bei Helix anmelden

*[English](user-guide.md)*

Ihre Organisation meldet Sie über ihren eigenen Anmeldedienst (den *Identitätsanbieter*) bei Helix an,
denselben, den Sie auch für andere Arbeitsanwendungen nutzen.

- [Anmelden](#anmelden)
- [Abmelden](#abmelden)
- [Wenn die Anmeldung nicht funktioniert](#wenn-die-anmeldung-nicht-funktioniert)
- [Zugriffstoken für Desktop- und Befehlszeilenwerkzeuge](#zugriffstoken-für-desktop--und-befehlszeilenwerkzeuge)

## Anmelden

1. Öffnen Sie Helix, zum Beispiel `https://bi.example.com/pentaho`.
2. Wählen Sie **Mit &lt;Ihre Organisation&gt; anmelden**.
3. Melden Sie sich wie gewohnt auf der Seite Ihrer Organisation an. Wenn Sie dort bereits angemeldet
   sind, entfällt dieser Schritt.
4. Sie sind zurück in Helix, auf der Seite, die Sie öffnen wollten, oder auf der Startseite.

![Die Anmeldeseite von Helix](../../helix-fork/login-page/after/sso-light-en-1280.png)

Was Sie in Helix tun können, ergibt sich aus Ihren Gruppen in Ihrer Organisation. Wenn etwas fehlt,
bitten Sie Ihren Administrator, Ihre Gruppen zu prüfen; Änderungen gelten ab der nächsten Anmeldung.

**Wenn Ihre Sitzung abläuft**, während Sie arbeiten, bittet Helix Sie in einem kleinen Fenster, sich erneut
anzumelden. Wählen Sie dort die Anmeldung über Ihre Organisation; danach machen Sie dort weiter, wo Sie
waren.

**Stattdessen mit Passwort anmelden** ist nur für lokale Helix-Konten gedacht, etwa das eines
Administrators. Das Passwort Ihres Organisationskontos funktioniert dort nicht.

## Abmelden

Verwenden Sie **Abmelden** im Benutzermenü der Konsole (unten in der linken Leiste). Damit werden Sie
von Helix und vom Anmeldedienst Ihrer Organisation abgemeldet, sodass sich die nächste Person am
Rechner neu anmelden muss.

## Wenn die Anmeldung nicht funktioniert

| Was Sie sehen | Was zu tun ist |
| --- | --- |
| „Die Anmeldung über &lt;Anbieter&gt; ist gerade nicht verfügbar“ | Der Anmeldedienst Ihrer Organisation ist nicht erreichbar. Versuchen Sie es in einigen Minuten erneut. |
| „Die Anmeldung per Single Sign-on war nicht möglich“ | Helix hat dieses Konto abgelehnt, zum Beispiel weil Ihr Benutzername zu einem anderen Helix-Konto gehört. Wenden Sie sich an Ihren Administrator und nennen Sie die Uhrzeit Ihres Versuchs. |
| „Dieses Google-Konto kann hier nicht verwendet werden“ | Sie haben ein privates Google-Konto verwendet. Melden Sie sich erneut an und wählen Sie Ihr Firmenkonto. Bietet Google keine Auswahl an, melden Sie sich zuerst bei Google vom privaten Konto ab. |
| Sie sind angemeldet, können aber etwas nicht sehen oder tun | Ihre Gruppen geben Ihnen diese Berechtigung in Helix nicht. Wenden Sie sich an Ihren Administrator. |

## Zugriffstoken für Desktop- und Befehlszeilenwerkzeuge

Spoon, Kitchen, Pan, Report Designer und die Befehlszeilenwerkzeuge für Import und Export können die
Anmeldeseite Ihrer Organisation nicht öffnen. Sie melden sich stattdessen mit Ihrem
**Helix-Benutzernamen** und einem **Zugriffstoken** als Passwort an.

### Ein Token erstellen

1. Öffnen Sie in der Helix-Konsole Ihr Benutzermenü (Ihr Name unten in der linken Leiste) und wählen
   Sie **Zugriffstoken**.
2. Geben Sie dem Token einen Namen, der sagt, wo es verwendet wird, etwa „Spoon auf meinem Laptop“,
   wählen Sie die Laufzeit und dann **Token erstellen**.
3. **Kopieren Sie das Token jetzt.** Helix zeigt es nur einmal an. Wenn Sie es verlieren, widerrufen
   Sie es und erstellen Sie ein neues.

   ![Ein neues Zugriffstoken, nur einmal angezeigt](images/access-tokens-new.png)

Erstellen Sie für jedes Werkzeug und jeden Rechner ein eigenes Token, damit Sie eines widerrufen
können, ohne die anderen zu beeinträchtigen. Gehen Sie mit Token so sorgfältig um wie mit einem
Passwort: Wer Ihren Benutzernamen und ein Token hat, kann Helix in Ihrem Namen nutzen.

### Ein Token verwenden

Geben Sie das Token überall dort ein, wo das Werkzeug nach Ihrem Helix-Passwort fragt. Ihr
Benutzername ist Ihr Helix-Benutzername, wie er unten in der linken Leiste der Konsole steht.

- **Spoon:** **Connect** (oben rechts) > **Pentaho Repository**, mit der Repository-URL
  `https://<server>/pentaho`. Melden Sie sich mit Ihrem Benutzernamen und dem Token als Passwort an.
- **Kitchen und Pan:** `-rep=<Repository-Name> -user=<Ihr Benutzername> -pass=<Token>`.
  Der Repository-Name ist der, den Sie der Verbindung in Spoon auf diesem Rechner gegeben haben.
- **Report Designer:** **File > Publish**, mit der Server-URL `https://<server>/pentaho`, Ihrem
  Benutzernamen und dem Token als Passwort.
- **Import und Export** (`import-export.sh` / `.bat`): `--url=https://<server>/pentaho
  --username=<Ihr Benutzername> --password=<Token>`.

Lesen Sie das Token in Skripten aus einer geschützten Datei oder einer Umgebungsvariablen, statt es in
das Skript zu schreiben.

### Ablauf und Widerruf

Der Dialog **Zugriffstoken** listet Ihre Token mit ihrem Ablaufdatum und dem Zeitpunkt der letzten
Verwendung auf.

- **Widerrufen** sperrt ein Token sofort, etwa wenn ein Laptop verloren geht oder ein Skript nicht mehr
  gebraucht wird.
- Wenn ein Token abläuft, schlägt die Anmeldung des Werkzeugs fehl. Erstellen Sie ein neues Token und
  tragen Sie es im Werkzeug ein.
- Auch Ihr Administrator kann Ihre Token widerrufen. Wird Ihr Helix-Konto entfernt, werden alle
  widerrufen.

Ein Token kann nur von Werkzeugen verwendet werden: Auf der Anmeldeseite funktioniert es nicht, und
mit ihm lassen sich keine weiteren Token erstellen.
