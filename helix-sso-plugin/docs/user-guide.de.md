# Mit Single Sign-on bei Helix anmelden

*[English](user-guide.md)*

Mit Single Sign-on (SSO) melden sich Personen über den eigenen Anmeldedienst Ihrer Organisation bei Helix
an, den *Identitätsanbieter*: denselben, den sie für E-Mail und andere Arbeitsanwendungen nutzen. Helix
unterstützt jeden OpenID-Connect-Identitätsanbieter, mit fertigen Voreinstellungen für **Okta**,
**Microsoft Entra ID** (Azure AD), **Google**, **Amazon Cognito**, **Auth0** und **Keycloak**.

Dieses Handbuch hat zwei Teile:

- **[Für alle](#teil-1-für-alle):** An- und Abmelden, was beim ersten Mal passiert, Sitzungen,
  Zugriffstoken für Desktop- und Befehlszeilenwerkzeuge und was zu tun ist, wenn die Anmeldung nicht
  funktioniert.
- **[Für Administratoren](#teil-2-für-administratoren):** jeden Identitätsanbieter Schritt für Schritt
  einrichten, die Einstellungsseite **Single Sign-on** Feld für Feld, Rollenzuordnung, mehrere Anbieter
  gleichzeitig, die lokale Administratoranmeldung, alle Einstellungen und Fehlermeldungen, eine Checkliste
  und ein Abschnitt zur Fehlerbehebung.

Das [Administratorhandbuch](admin-guide.de.md) enthält dieselben Einstellungen als Referenz, dazu die
Installation, API-Bearer-Token für Dienste und die Sicherheitshinweise.

**Inhalt**

- [Teil 1: Für alle](#teil-1-für-alle)
  - [Anmelden](#anmelden)
  - [Ihre erste Anmeldung](#ihre-erste-anmeldung)
  - [Was Sie dürfen: Ihre Rollen](#was-sie-dürfen-ihre-rollen)
  - [Wenn Ihre Sitzung abläuft](#wenn-ihre-sitzung-abläuft)
  - [Abmelden](#abmelden)
  - [Zugriffstoken für Desktop- und Befehlszeilenwerkzeuge](#zugriffstoken-für-desktop--und-befehlszeilenwerkzeuge)
  - [Wenn die Anmeldung nicht funktioniert](#wenn-die-anmeldung-nicht-funktioniert)
- [Teil 2: Für Administratoren](#teil-2-für-administratoren)
  - [Bevor Sie beginnen](#bevor-sie-beginnen)
  - [So funktioniert Single Sign-on in Helix](#so-funktioniert-single-sign-on-in-helix)
  - [Die Einstellungsseite Single Sign-on](#die-einstellungsseite-single-sign-on)
  - [Keycloak, Schritt für Schritt (mit vollständigem Durchgang)](#keycloak)
  - [Okta](#okta)
  - [Microsoft Entra ID (Azure AD)](#microsoft-entra-id-azure-ad)
  - [Google](#google)
  - [Amazon Cognito](#amazon-cognito)
  - [Auth0](#auth0)
  - [Jeder andere OpenID-Connect-Anbieter](#jeder-andere-openid-connect-anbieter)
  - [Mehrere Identitätsanbieter gleichzeitig](#mehrere-identitätsanbieter-gleichzeitig)
  - [Lokale Administratoranmeldung neben SSO](#lokale-administratoranmeldung-neben-sso)
  - [Wer sich anmelden darf: zulässige Domains und Mandanten](#wer-sich-anmelden-darf-zulässige-domains-und-mandanten)
  - [Gruppen Helix-Rollen zuordnen](#gruppen-helix-rollen-zuordnen)
  - [Erste Anmeldung, Benutzerdatensätze und bestehende Konten](#erste-anmeldung-benutzerdatensätze-und-bestehende-konten)
  - [Abmeldung und Sitzungsdauer](#abmeldung-und-sitzungsdauer)
  - [Zugriffstoken: Einstellungen für Administratoren](#zugriffstoken-einstellungen-für-administratoren)
  - [Alle Einstellungen in sso.properties](#alle-einstellungen-in-ssoproperties)
  - [Alle Meldungen und was zu tun ist](#alle-meldungen-und-was-zu-tun-ist)
  - [Checkliste für Administratoren](#checkliste-für-administratoren)
  - [Fehlerbehebung und FAQ](#fehlerbehebung-und-faq)

Auf den Bildern läuft Helix unter `http://localhost:8730/pentaho` und ein Test-Keycloak unter
`http://localhost:8733`. Auf Ihrem Server verwenden Sie Ihre eigenen Adressen, etwa
`https://bi.example.com/pentaho`.

---

# Teil 1: Für alle

## Anmelden

1. Öffnen Sie Helix im Browser, zum Beispiel `https://bi.example.com/pentaho`.
2. Wählen Sie **Mit &lt;Ihre Organisation&gt; anmelden**. Den Namen auf der Schaltfläche hat Ihr
   Administrator vergeben, etwa „Mit Example Corp anmelden“.

   ![Die Anmeldeseite von Helix mit Single Sign-on](images/signin-sso.png)

3. Die Anmeldeseite Ihrer Organisation öffnet sich. Melden Sie sich dort wie gewohnt an, mit Ihrem
   Arbeitskonto, Ihrem Passwort und einem eventuellen zweiten Schritt (eine App, ein Code, ein
   Sicherheitsschlüssel). Wenn Sie dort bereits angemeldet sind, zum Beispiel für Ihre E-Mail, entfällt
   dieser Schritt und Sie kommen direkt zu Helix zurück.

   ![Die eigene Anmeldeseite des Identitätsanbieters (hier Keycloak)](images/keycloak-07-signin-filled.png)

4. Sie sind zurück in Helix, auf der Seite, die Sie öffnen wollten, oder auf **Start**. Ihr Benutzername
   steht unten in der linken Leiste.

   ![Bei Helix angemeldet](images/signin-done-home.png)

**Mehr als eine Schaltfläche?** Ihre Organisation lässt die Anmeldung vielleicht über mehr als einen Dienst
zu, zum Beispiel für Mitarbeitende über den einen und für Partner über den anderen. Wählen Sie den, zu dem
Ihr Konto gehört.

![Die Anmeldeseite mit zwei Identitätsanbietern](images/signin-two-providers.png)

**Stattdessen mit Passwort anmelden** öffnet das klassische Formular mit Benutzername und Passwort. Es ist
nur für *lokale* Helix-Konten gedacht, etwa das des Administrators. Das Passwort Ihres Organisationskontos
funktioniert dort nicht.

![Stattdessen mit Passwort anmelden, geöffnet](images/signin-password-open.png)

## Ihre erste Anmeldung

Bei Ihrer ersten Anmeldung legt Helix Ihr Helix-Konto selbst an. Sie müssen nichts ausfüllen und kein
Passwort wählen.

- Ihr **Helix-Benutzername** stammt aus Ihrem Organisationskonto: meist Ihr Anmeldename (`alex.morgan`)
  oder Ihre E-Mail-Adresse (`alex.morgan@example.com`), je nach Identitätsanbieter. Er ändert sich später
  nicht, auch wenn sich Ihr Name in Ihrer Organisation ändert.
- Sie erhalten einen **Basisordner** unter `/home/<your user name>`, wie jeder Helix-Benutzer.
- Ihre **Rollen**, und damit, was Sie dürfen, ergeben sich aus Ihren Gruppen in Ihrer Organisation (siehe
  unten).

Schlägt die erste Anmeldung mit „Die Anmeldung per Single Sign-on war nicht möglich“ fehl, gehört Ihr
Benutzername vielleicht schon zu einem anderen Helix-Konto. Wenden Sie sich an Ihren Administrator.

## Was Sie dürfen: Ihre Rollen

Was Sie in Helix sehen und tun dürfen, hängt von Ihren **Rollen** ab, etwa *Report Author* oder
*Business Analyst*. Mit Single Sign-on stammen Ihre Rollen aus Ihren **Gruppen in Ihrer Organisation**.
Ihr Administrator legt fest, welche Gruppe welche Rolle gibt.

- Rollen werden **bei jeder Anmeldung** aktualisiert. Wenn Sie gerade erst einer Gruppe hinzugefügt wurden,
  melden Sie sich ab und wieder an.
- Fehlt etwas (ein Menü, die Schaltfläche **Planen**, **Verwaltung**), bitten Sie Ihren Administrator, Ihre
  Gruppen zu prüfen. In Helix selbst kann er die Rollen eines SSO-Benutzers nicht ändern.
- Wer sich mit Google anmeldet, erhält nur die Grundrolle, es sei denn, der Administrator nennt die Person
  in den Einstellungen: Google sendet keine Gruppen.

## Wenn Ihre Sitzung abläuft

Helix meldet Sie nach **2 Stunden ohne Aktivität** ab (Ihr Administrator kann das ändern). Passiert das,
während Sie arbeiten, bittet Helix Sie in einem kleinen Fenster, sich erneut anzumelden, und behält Ihre
geöffneten Seiten und alles, was Sie gerade geändert haben.

![Ihre Sitzung ist abgelaufen](images/session-ended.png)

- Wählen Sie **Mit &lt;Ihre Organisation&gt; anmelden**. Ein kleines Anmeldefenster öffnet sich; melden Sie
  sich dort an, falls Sie gefragt werden. Wenn Sie in Ihrer Organisation noch angemeldet sind, schließt es
  sich nach einem Moment von selbst. Sie machen dort weiter, wo Sie waren. Blockiert Ihr Browser das
  Fenster, öffnet Helix stattdessen die volle Anmeldeseite und bringt Sie danach zurück.
- **oder mit Benutzername und Kennwort** ist nur für lokale Helix-Konten gedacht.
- **Stattdessen die Anmeldeseite verwenden** verlässt die Seite und öffnet die normale Anmeldeseite.
- **Nicht jetzt** schließt das Fenster. Was Sie in diesem Moment tun wollten (etwas öffnen oder speichern),
  wird nicht ausgeführt; melden Sie sich erneut an, bevor Sie weitermachen.

Meldungen in diesem Fenster:

| Meldung | Was zu tun ist |
| --- | --- |
| Die Single-Sign-on-Anmeldung ist fehlgeschlagen. Versuchen Sie es erneut oder verwenden Sie Ihr Kennwort. | Wählen Sie die Anmeldeschaltfläche erneut. Passiert es immer wieder, verwenden Sie **Stattdessen die Anmeldeseite verwenden**. |
| Dieses Google-Konto kann hier nicht verwendet werden. Melden Sie sich mit Ihrem Firmenkonto an. | Sie haben ein privates Google-Konto gewählt. Wählen Sie die Schaltfläche erneut und nehmen Sie Ihr Firmenkonto. |
| Sie sind noch nicht angemeldet. Versuchen Sie es erneut. | Das Anmeldefenster wurde geschlossen, bevor die Anmeldung fertig war. Wählen Sie die Schaltfläche erneut. |
| Benutzername oder Kennwort stimmt nicht. Versuchen Sie es erneut. | Nur für lokale Konten: Prüfen Sie Benutzername und Kennwort. |

## Abmelden

1. Wählen Sie Ihren Namen unten in der linken Leiste.
2. Wählen Sie **Abmelden**.

![Das Benutzermenü](images/user-menu.png)

Damit werden Sie von Helix **und** vom Anmeldedienst Ihrer Organisation abgemeldet, sodass sich die nächste
Person am Rechner neu anmelden muss. Sie sehen die Anmeldeseite mit „Sie haben sich abgemeldet.“

![Abgemeldet](images/signin-signed-out.png)

Zwei Ausnahmen: **Google** und **Amazon Cognito** bieten das nicht an. Wenn Sie sich von Helix abmelden,
werden Sie nur von Helix abgemeldet; bei Ihrem Google-Konto oder bei Cognito bleiben Sie angemeldet, bis Sie
sich dort abmelden. Melden Sie sich an einem gemeinsam genutzten Rechner auch bei Google ab, oder schließen
Sie den Browser.

## Zugriffstoken für Desktop- und Befehlszeilenwerkzeuge

Spoon, Kitchen, Pan, Report Designer und die Befehlszeilenwerkzeuge für Import und Export können die
Anmeldeseite Ihrer Organisation nicht öffnen. Sie melden sich stattdessen mit Ihrem **Helix-Benutzernamen**
und einem **Zugriffstoken** statt eines Passworts an. Skripte und andere Scheduler (etwa Airflow oder cron)
verwenden sie ebenfalls.

### Ein Token erstellen

1. Wählen Sie Ihren Namen unten in der linken Leiste und dann **Zugriffstoken**.

   ![Das Fenster Zugriffstoken](images/access-tokens-dialog.png)

2. Füllen Sie aus:
   - **Name:** wo das Token verwendet wird, etwa „Spoon auf meinem Laptop“. Pflichtfeld.
   - **Läuft ab in:** 30, 90, 180 oder 365 Tagen. Ihr Administrator legt den Standard (90 Tage) und die
     längste erlaubte Laufzeit fest; längere Laufzeiten werden nicht angeboten.
   - **Verwendbar für:**
     - **Alles, was Sie dürfen** (Standard): Das Token kann alles tun, was Sie in Helix dürfen.
     - **Zeitpläne aus einem anderen Scheduler ausführen:** Das Token kann Ihre Zeitpläne nur auflisten und
       sofort ausführen, für ein Werkzeug wie Airflow oder cron. Es ist mit „Nur Zeitpläne ausführen“
       gekennzeichnet.
3. Wählen Sie **Token erstellen**.
4. **Kopieren Sie das Token jetzt** mit **Kopieren**. Helix zeigt es nur einmal an. Wenn Sie es verlieren,
   widerrufen Sie es und erstellen Sie ein neues.

   ![Ein neues Zugriffstoken, nur einmal angezeigt](images/access-tokens-new.png)

Erstellen Sie für jedes Werkzeug und jeden Rechner ein eigenes Token, damit Sie eines widerrufen können,
ohne die anderen zu beeinträchtigen. Gehen Sie mit Token so sorgfältig um wie mit einem Passwort: Wer Ihren
Benutzernamen und ein Token hat, kann Helix in Ihrem Namen nutzen.

### Ein Token verwenden

Geben Sie das Token überall dort ein, wo das Werkzeug nach Ihrem Helix-Passwort fragt. Ihr Benutzername ist
Ihr Helix-Benutzername, wie er unten in der linken Leiste der Konsole steht.

- **Spoon:** **Connect** (oben rechts) > **Pentaho Repository**, mit der Repository-URL
  `https://<server>/pentaho`. Melden Sie sich mit Ihrem Benutzernamen und dem Token als Passwort an.
- **Kitchen und Pan:** `-rep=<repository name> -user=<your user name> -pass=<token>`. Der Repository-Name
  ist der, den Sie der Verbindung in Spoon auf diesem Rechner gegeben haben.
- **Report Designer:** **File > Publish**, mit der Server-URL `https://<server>/pentaho`, Ihrem
  Benutzernamen und dem Token als Passwort.
- **Import und Export** (`import-export.sh` / `.bat`): `--url=https://<server>/pentaho --username=<your
  user name> --password=<token>`.
- **Skripte, die die REST-API aufrufen:** HTTP-Basic-Authentifizierung mit Ihrem Benutzernamen und dem
  Token.

Lesen Sie das Token in Skripten aus einer geschützten Datei oder einer Umgebungsvariablen, statt es in das
Skript zu schreiben.

### Token ansehen, widerrufen und ersetzen

Das Fenster **Zugriffstoken** listet Ihre Token mit ihrem Ablaufdatum auf, mit dem Zeitpunkt der letzten
Verwendung und bei eingeschränkten Token mit „Nur Zeitpläne ausführen“.

![Ihre Token](images/access-tokens-list.png)

- **Widerrufen** sperrt ein Token sofort, etwa wenn ein Laptop verloren geht oder ein Skript nicht mehr
  gebraucht wird.
- Wenn ein Token abläuft, schlägt die Anmeldung des Werkzeugs fehl. Erstellen Sie ein neues Token und
  tragen Sie es im Werkzeug ein.
- Sie können bis zu 10 Token haben (Ihr Administrator kann eine andere Grenze setzen). An der Grenze meldet
  Helix „Sie haben 10 Token, die Höchstzahl. Widerrufen Sie eines, um ein neues zu erstellen.“
- Auch Ihr Administrator kann Ihre Token widerrufen. Wird Ihr Helix-Konto entfernt, funktioniert keines
  mehr.

Ein Token funktioniert nur in Werkzeugen und API-Aufrufen: Auf der Anmeldeseite funktioniert es nicht, und
mit ihm lassen sich keine weiteren Token erstellen. Sind Sie mit einem Token angemeldet und versuchen es,
meldet Helix „Melden Sie sich mit Passwort oder Single Sign-on an, um Zugriffstoken zu erstellen.“

**Token für Skripte** unter **Verwaltung** ist etwas anderes: Token für die Skriptkonten des
Plugin-Managers, die nur die Befehlszeile `helix-plugins` verwendet. Siehe das Handbuch zum Plugin-Manager.

## Wenn die Anmeldung nicht funktioniert

| Was Sie sehen | Was es bedeutet | Was zu tun ist |
| --- | --- | --- |
| „Die Anmeldung über &lt;Anbieter&gt; ist gerade nicht verfügbar. Versuchen Sie es in einigen Minuten erneut oder melden Sie sich unten an, wenn Sie ein lokales Konto haben.“ | Helix erreicht den Anmeldedienst Ihrer Organisation nicht. | Versuchen Sie es in einigen Minuten erneut. Hält es an, sagen Sie Ihrem Administrator Bescheid. |
| „Single Sign-on ist gerade nicht verfügbar. …“ | Dasselbe, für einen Anmeldedienst, der nicht mehr eingerichtet ist. | Laden Sie die Anmeldeseite neu; sagen Sie Ihrem Administrator Bescheid. |
| „Die Anmeldung per Single Sign-on war nicht möglich. Wenn das wiederholt passiert, wenden Sie sich an Ihren Administrator.“ | Ihre Organisation hat Sie angemeldet, aber Helix hat das Konto abgelehnt: zum Beispiel gehört Ihr Benutzername zu einem anderen Helix-Konto, oder Ihr Konto darf Helix nicht verwenden. | Wenden Sie sich an Ihren Administrator und nennen Sie die Uhrzeit Ihres Versuchs. |
| „Dieses Google-Konto kann hier nicht verwendet werden. Melden Sie sich mit Ihrem Firmenkonto an. Wenn Google keine Auswahl anbietet, melden Sie sich zuerst bei Google von diesem Konto ab.“ | Sie haben ein privates Google-Konto verwendet oder eines einer anderen Firma. | Wählen Sie erneut **Anmelden** und nehmen Sie Ihr Firmenkonto. Wählt Google von selbst das falsche, melden Sie sich zuerst bei Google davon ab. |
| Eine Fehlerseite **beim Anmeldedienst Ihrer Organisation**, etwa „Invalid parameter: redirect_uri“, „redirect_uri_mismatch“ oder „AADSTS50011“ | Helix ist beim Anmeldedienst nicht richtig eingerichtet. | Sagen Sie Ihrem Administrator Bescheid; Sie selbst können das nicht beheben. |
| „You are not assigned to this application“ oder Ähnliches beim Anmeldedienst Ihrer Organisation | Ihr Konto hat dort keinen Zugang zu Helix erhalten. | Bitten Sie Ihren Administrator, Sie zuzuweisen. |
| „Benutzername und Passwort stimmen nicht überein.“ | Nur bei **Stattdessen mit Passwort anmelden**. | Nur für lokale Konten: Ihr Organisationspasswort funktioniert dort nicht. Verwenden Sie stattdessen **Mit … anmelden**. |
| „Zu viele fehlgeschlagene Anmeldungen. Dieses Konto ist eine Weile gesperrt: Versuchen Sie es später erneut oder wenden Sie sich an Ihren Administrator.“ | Zu viele falsche Passwörter im Passwortformular. | Warten Sie, oder wenden Sie sich an Ihren Administrator. |
| Sie sind angemeldet, können aber etwas nicht sehen oder tun | Ihre Gruppen geben Ihnen diese Rolle nicht. | Bitten Sie Ihren Administrator, Ihre Gruppen zu prüfen. Melden Sie sich nach einer Änderung ab und wieder an. |
| Spoon, Kitchen oder ein Skript meldet, dass Ihre Anmeldung fehlgeschlagen ist | Das Token ist falsch, abgelaufen oder widerrufen, oder Sie haben Ihr Organisationspasswort verwendet. | Erstellen Sie ein neues Zugriffstoken und verwenden Sie es als Passwort. |

![Anmeldung über einen Anbieter, der nicht verfügbar ist](images/signin-error-unavailable.png)

![Anmeldung abgelehnt](images/signin-error-refused.png)

---

# Teil 2: Für Administratoren

## Bevor Sie beginnen

**Wer SSO einrichten kann:** Personen mit der Berechtigung **Sicherheit verwalten** (die Rolle
*Administrator* hat sie). Nur sie sehen **Verwaltung > Single Sign-on**, und nur, wenn das Helix-SSO-Plugin
installiert ist. Fehlt die Seite, installieren Sie zuerst das Plugin (siehe das
[Administratorhandbuch](admin-guide.de.md#plugin-installieren)).

Sie brauchen:

1. **Die Adresse, unter der Personen Helix nutzen**, etwa `https://bi.example.com`. Die Beispiele unten
   nennen sie `<server>`.
2. **Administratorzugang zu Ihrem Identitätsanbieter**, um Helix dort als Anwendung zu registrieren.
3. **Eine ID für jeden Identitätsanbieter** in Helix: einen kurzen Namen aus Buchstaben, Ziffern, `-` und
   `_`, etwa `okta` oder `entra`. Sie ist Teil der Rückleitungsadresse und kann später nicht geändert
   werden.
4. **Ein lokales Administratorkonto, das weiter funktioniert**, wenn SSO es nicht tut (das „Notfallkonto“).
   Das eingebaute `admin` ist eines. Siehe [Lokale Administratoranmeldung](#lokale-administratoranmeldung-neben-sso).
5. **Welche Gruppen welche Helix-Rollen geben sollen.** Planen Sie die Gruppen zuerst beim
   Identitätsanbieter, zum Beispiel `helix-admins`, `helix-authors` und `helix-readers`.

## So funktioniert Single Sign-on in Helix

Helix verwendet **OpenID Connect** mit dem *Authorization-Code-Flow*. Bei jedem Identitätsanbieter
registrieren Sie Helix als **Webanwendung** (einen „vertraulichen Client“, confidential client) mit diesen
Werten:

| Was | Wert |
| --- | --- |
| Anwendungstyp | Webanwendung, vertraulich (confidential), Authorization-Code-Flow |
| Weiterleitungs-URI für die Anmeldung (Callback) | `https://<server>/pentaho/login/oauth2/code/<id>` |
| Weiterleitungs-URI nach der Abmeldung (Post-Logout) | `https://<server>/pentaho/index.jsp` |
| Scopes | `openid profile email` |
| Gruppen | ein **Gruppen-Claim** im ID-Token (Claim-Name `groups`, sofern Sie nichts anderes angeben) |
| Client-Authentifizierung | ein Client-Geheimnis oder ein privater Schlüssel (`private_key_jwt`) |

Helix zeigt Ihnen die genauen beiden Adressen für Ihren Server und Ihre ID im Bereich
**Identitätsanbieter hinzufügen** an.

Was bei einer Anmeldung passiert:

1. Die Person wählt **Mit … anmelden**. Helix schickt den Browser zum Identitätsanbieter
   (`/pentaho/oauth2/authorization/<id>`). Vorher prüft es, ob der Anbieter antwortet (bis zu 2 Sekunden);
   wenn nicht, meldet die Anmeldeseite, dass der Anbieter nicht verfügbar ist.
2. Die Person meldet sich beim Identitätsanbieter an, der sie zur Weiterleitungs-URI zurückschickt.
3. Helix prüft das ID-Token (Signatur, Aussteller, Zielgruppe, Ablauf) und dann seine eigenen Regeln:
   zulässige Domains und Mandanten, reservierte und bestehende Benutzernamen.
4. Helix nimmt den **Benutzernamen** aus einem Claim (`preferred_username`, sofern die Voreinstellung oder
   Ihre Einstellungen nichts anderes sagen) und die **Gruppen** aus einem anderen, ordnet die Gruppen
   Rollen zu und meldet die Person an.

**Voreinstellungen für Anbieter.** In den Einstellungen wählt `provider` eine Voreinstellung, die den
Aussteller aus den Begriffen des Anbieters ermittelt (eine Okta-Domain, ein Entra-Mandant …) und die Claims
verwendet, die dieser Anbieter sendet:

| Anbieter | `provider=` (ebenfalls akzeptiert) | Sie geben an | Aussteller, den Helix ermittelt | Benutzername | Gruppen |
| --- | --- | --- | --- | --- | --- |
| Keycloak | `keycloak` | `base-url`, `realm` | `<base-url>/realms/<realm>` | `preferred_username` | `groups` |
| Okta | `okta` | `domain`, optional `authorization-server` | `https://<domain>` oder `https://<domain>/oauth2/<server>` | `preferred_username` | `groups` |
| Microsoft Entra ID | `entra` (`azure`, `azure-ad`, `azuread`, `microsoft`) | `tenant`, optional `authority-host` | `https://login.microsoftonline.com/<tenant>/v2.0` | `preferred_username` (der UPN) | `groups` (Objekt-IDs) |
| Google | `google` | nichts; `allowed-domains` ist Pflicht | `https://accounts.google.com` | `email` | keine |
| Amazon Cognito | `cognito` (`aws`, `aws-cognito`) | `user-pool-id`, optional `region` | `https://cognito-idp.<region>.amazonaws.com/<pool id>` | `cognito:username` | `cognito:groups` |
| Auth0 | `auth0` | `domain` | `https://<domain>/` | `email` | Ihr eigener Claim |
| Jeder andere | `oidc` (Standard) | `issuer-uri` | wie angegeben | `preferred_username` | `groups` |

Was Sie selbst setzen (`issuer-uri`, `user-name-claim`, `groups-claim`), hat Vorrang vor der
Voreinstellung.

## Die Einstellungsseite Single Sign-on

Unter **Verwaltung > Single Sign-on** ändern Sie die Identitätsanbieter, die Rollenzuordnung und die
Anmeldeseite, ohne Dateien zu bearbeiten oder den Server neu zu starten. Die Seite hat drei Karten:
**Identitätsanbieter**, **Rollen** und **Anmeldeseite**, und unten **Speichern** / **Änderungen verwerfen**.

![Die Seite Single Sign-on, bevor ein Anbieter hinzugefügt ist](images/sso-tab-empty.png)

Im Auslieferungszustand gibt es keinen Identitätsanbieter: „Noch keine Identitätsanbieter. Die Anmeldung
erfolgt nur mit dem Helix-Kennwort.“ Die Anmeldeseite zeigt dann nur das Passwortformular.

![Die Anmeldeseite ohne Single Sign-on](images/signin-password-only.png)

### Karte Identitätsanbieter

Jeder Anbieter wird mit seiner Schaltflächenbeschriftung, seiner ID, **Anbieter**, **Aussteller-URL**,
**Client-ID** und der Herkunft seines **Client-Geheimnisses** aufgeführt, dazu:

- **Bei der Anmeldung anzeigen** (standardmäßig an). Aus blendet die Schaltfläche des Anbieters auf der
  Anmeldeseite aus. Sonst ändert sich nichts: Seine eigene Anmeldeadresse
  (`/pentaho/oauth2/authorization/<id>`) und seine API-Token funktionieren weiter. Nutzen Sie das, um einen
  neuen Anbieter zu testen, bevor Personen ihn sehen, oder für einen Anbieter, den nur einige Personen
  verwenden sollen (schicken Sie ihnen die Adresse).
- **Bearbeiten** öffnet den Bereich des Anbieters. Die ID kann nicht geändert werden: „Die ID kann nicht
  geändert werden. Der Anbieter leitet zurück an …“.
- **Entfernen** fragt „&lt;Name&gt; entfernen?“. Beim Speichern verschwindet seine Anmeldeschaltfläche.
  Darüber angemeldete Personen bleiben angemeldet, bis sie sich abmelden; ihre Helix-Konten, Dateien und
  Zeitpläne bleiben erhalten. Seine Verknüpfungen mit lokalen Konten, Dienstkonten und seine eigenen
  Rollenzuordnungen werden ebenfalls entfernt.
- **Identitätsanbieter hinzufügen** öffnet den unten beschriebenen Bereich.

![Zwei Identitätsanbieter](images/sso-providers-two.png)

### Der Bereich Identitätsanbieter hinzufügen, Feld für Feld

| Feld | Was Sie eintragen | Standard und Grenzen |
| --- | --- | --- |
| **Anbieter** | Die Art des Identitätsanbieters: Microsoft Entra ID, Google, Okta, Auth0, Amazon Cognito, Keycloak oder Anderer OpenID-Connect-Anbieter. Die Felder darunter ändern sich mit der Auswahl, und ein Hinweis nennt, was dieser Anbieter braucht. | Anderer OpenID-Connect-Anbieter |
| **ID** | Ein kurzer Name, etwa `okta`. Sie ist Teil der Rückleitungsadresse, die unter dem Feld steht. | Buchstaben, Ziffern, `-` und `_`, 1 bis 64. Nach dem Speichern nicht mehr änderbar. Muss eindeutig sein. |
| **Beschriftung der Schaltfläche** | Der Name auf der Schaltfläche: „Mit *Beschriftung* anmelden“. | Leer verwendet die ID. |
| Anbieterfelder | Entra: **Verzeichnis-ID (Mandanten-ID)**, **Authority-Host**. Okta: **Domain**, **Autorisierungsserver**. Auth0: **Domain**. Amazon Cognito: **User-Pool-ID**, **Region**. Keycloak: **Keycloak-Adresse**, **Realm**. Andere: **Aussteller-URL**. | Siehe den Abschnitt des jeweiligen Anbieters. |
| „Helix ermittelt den Aussteller: …“ | Zeigt den Aussteller, der sich aus den Feldern ergibt. | Nur lesbar. |
| **Verbindung testen** | Prüft, ob der Server den Anbieter erreicht (siehe unten). | Prüft weder Client-ID noch Geheimnis. |
| **Client-ID** | Die Client- oder Anwendungs-ID, die Ihnen der Anbieter gegeben hat. | Pflichtfeld. |
| **Client-Geheimnis** | Eine der Optionen: **Aus einer Umgebungsvariablen auf dem Server lesen** (mit dem Namen der Variablen), **Geheimnis eingeben** oder **Keines: ein öffentlicher Client (PKCE schützt die Anmeldung)**. Beim Bearbeiten: **Aktuelles Geheimnis behalten**. | Umgebungsvariable, mit dem Namen `HELIX_SSO_SECRET`, bis Sie ihn ändern. |
| **Bereiche (Scopes)** | Die Scopes, die Helix anfordert, durch Kommas getrennt. | `openid, profile, email`. Muss `openid` enthalten. |
| **API-Zielgruppe (Audience)** | Optional. Erlaubt Diensten, die Helix-REST-API mit den eigenen Zugriffstoken dieses Anbieters aufzurufen, wenn diese diese Zielgruppe tragen. Siehe das [Administratorhandbuch](admin-guide.de.md#dienste-die-die-api-mit-token-des-identitätsanbieters-aufrufen). | Leer: aus. |
| **Wer sich anmelden darf: Zulässige Domains** | Durch Kommas getrennte E-Mail-Domains. Nur Personen, deren bestätigte E-Mail-Adresse in einer davon liegt, dürfen sich anmelden. Für Google: Ihre Google-Workspace-Domains (Pflicht). | Leer lässt alle zu. `*` lässt alle zu. |
| **Zulässige Mandanten** (nur Entra) | Durch Kommas getrennte Verzeichnis-IDs (Mandanten-IDs), die sich anmelden dürfen. | Pflicht mit `organizations` oder `common`. `*` lässt jede Organisation zu. |
| **Benutzernamen nach Mandant** (Entra, mehrere Mandanten) | Für jeden Mandanten die Domains der Benutzernamen, die zu ihm gehören. **Mandant hinzufügen** fügt eine Zeile hinzu. | Nötig bei mehr als einem zulässigen Mandanten. |
| **Neue Benutzernamen in anderen Domains akzeptieren** (Entra, mehrere Mandanten) | Der erste zulässige Mandant, der einen solchen Namen sendet, behält ihn. | Aus. Gilt nie für bestehende lokale Konten. |
| **Erweitert: Aussteller-URL ersetzen** | Ersetzt den Aussteller, den der Anbietertyp ermittelt. | Leer. |
| **Erweitert: Benutzernamen-Claim** | Der Claim, der zum Helix-Benutzernamen wird. | Leer verwendet den der Voreinstellung (`preferred_username`, `email` oder `cognito:username`). |
| **Erweitert: Gruppen-Claim** | Der Claim mit den Gruppen der Person. | Leer verwendet den der Voreinstellung (`groups` oder `cognito:groups`). |
| **Erweitert: E-Mail-Adressen akzeptieren, die der Anbieter nicht bestätigt hat** | Nur für einen Anbieter, der Adressen sendet, die er selbst kontrolliert. | Aus. |
| (unten) „Tragen Sie diese beim Anbieter ein. Die Anmeldung kehrt zu … zurück, die Abmeldung zu ….“ | Die beiden Adressen, die Sie beim Anbieter registrieren. | Nur lesbar. |

**Die drei Möglichkeiten für das Client-Geheimnis:**

- **Aus einer Umgebungsvariablen auf dem Server lesen** (empfohlen): Das Geheimnis bleibt aus den Dateien
  von Helix heraus. Setzen Sie die Variable für den Serverprozess (zum Beispiel in `start-pentaho.sh` oder
  in Ihrem Dienstmanager) **vor dem Start des Servers**; eine später gesetzte Variable braucht einen
  Neustart. In der Datei steht dann `client-secret=env:NAME`.
- **Geheimnis eingeben:** Helix speichert es verschlüsselt in `sso.properties` (`ENC:…`), nur für das Konto
  des Servers lesbar, und zeigt es nie wieder an. Es gilt sofort.
- **Keines: ein öffentlicher Client:** für einen Anbieter, der ohne Geheimnis eingerichtet ist; PKCE
  schützt die Anmeldung.
- Einen **privaten Schlüssel** statt eines Geheimnisses richten Sie nur in der Datei ein; der Bereich zeigt
  dann **Privater Schlüssel (in der Datei eingetragen)**. Jede andere Auswahl entfernt beim Speichern die
  Einstellungen des Schlüssels (die Schlüsseldatei bleibt). Siehe
  [Ein privater Schlüssel statt eines Client-Geheimnisses](admin-guide.de.md#ein-privater-schlüssel-statt-eines-client-geheimnisses).

**Fertig** schließt den Bereich; gespeichert wird erst, wenn Sie auf der Seite **Speichern** wählen.
Solange etwas fehlt, ist **Fertig** nicht verfügbar; zeigen Sie darauf, um den Grund zu sehen (zum Beispiel
„Google braucht mindestens eine zulässige Domain, oder * für jedes Google-Konto.“).

### Verbindung testen

**Verbindung testen** fragt vom Helix-Server aus beim Anbieter sein Discovery-Dokument und seine
Signaturschlüssel ab und zeigt vier Prüfungen:

| Prüfung | Bestanden, wenn |
| --- | --- |
| **Discovery-Dokument** | `<issuer>/.well-known/openid-configuration` antwortet. |
| **Aussteller stimmt überein** | Das Dokument nennt genau den Aussteller, den Helix verwendet. |
| **Anmelde- und Token-Endpunkte** | Es nennt den Autorisierungs-, den Token- und den Schlüssel-Endpunkt. |
| **Signaturschlüssel** | Der Schlüssel-Endpunkt liefert mindestens einen Schlüssel. |

![Alle vier Prüfungen bestanden](images/sso-test-connection.png)

Alle bestanden: „Der Server erreicht diesen Anbieter. Für die Anmeldung müssen dort außerdem Client-ID,
Geheimnis und Rückleitungsadresse registriert sein.“ Der Test kann weder die Client-ID noch das Geheimnis
noch die Weiterleitungs-URI prüfen: Melden Sie sich einmal an, um diese zu prüfen.

Eine fehlgeschlagene Prüfung nennt den Grund, etwa „cannot reach localhost: ConnectException“ (falsche
Adresse oder eine Firewall zwischen Server und Anbieter), „the document names another issuer“ (der
Aussteller muss genau übereinstimmen, einschließlich `http`/`https`, eines abschließenden `/` und des
Hostnamens), „missing …“ oder „no signing keys at jwks_uri“.

![Ein fehlgeschlagener Test](images/sso-test-connection-failed.png)

### Karte Rollen

- **Jede Single-Sign-on-Person erhält:** die Rolle, die jede Person erhält, die sich per SSO anmeldet,
  zusätzlich zu den Rollen aus ihren Gruppen. Standard **Authenticated**.
- **Gruppe beim Identitätsanbieter / Anbieter / Helix-Rollen:** eine Zeile je Gruppe. Geben Sie den
  Gruppennamen genau so ein, wie der Anbieter ihn sendet, wählen Sie **Rolle hinzufügen…**, um eine oder
  mehrere Helix-Rollen hinzuzufügen, und **×**, um eine zu entfernen. Das Papierkorbsymbol entfernt die
  Zeile. **Gruppe hinzufügen** fügt eine Zeile hinzu.
- **Anbieter** (bei mehr als einem Identitätsanbieter angezeigt): für welchen Anbieter die Gruppe dieser
  Zeile gilt, oder **Alle Anbieter**. „Ein Anbieter mit eigenen Zeilen verwendet nur diese. Die anderen
  verwenden die Zeilen für alle Anbieter.“

![Zeilen für Gruppen und Rollen](images/sso-tab-keycloak-saved.png)

### Karte Anmeldeseite

**Direkt zum Identitätsanbieter weiterleiten:** Die Anmeldeseite überspringt sich selbst und schickt
Personen direkt zum Anbieter. Nur verfügbar, wenn genau ein Anbieter bei der Anmeldung angezeigt wird („Nur
verfügbar, wenn genau ein Identitätsanbieter bei der Anmeldung angezeigt wird.“). Der lokale Administrator
kann sich weiterhin unter `/pentaho/Login?local=1` anmelden.

### Speichern, Änderungen verwerfen und wann ein Neustart nötig ist

- **Speichern** prüft die Einstellungen genau so, wie es der Server beim Start täte. Ist etwas falsch,
  meldet es „Nicht gespeichert: &lt;Problem&gt;“ und speichert nichts. Wenn es klappt: „Single-Sign-on-Einstellungen
  gespeichert. Sie gelten ab der nächsten Anmeldung.“ Bereits angemeldete Personen bleiben angemeldet.
- **Änderungen verwerfen** kehrt zu den gespeicherten Einstellungen zurück.
- Hat jemand anderes zwischendurch gespeichert, meldet Helix „Jemand hat die Single-Sign-on-Einstellungen
  geändert, seit diese Seite geladen wurde. Laden Sie die Seite neu und nehmen Sie Ihre Änderungen erneut
  vor.“, statt dessen Änderungen zu überschreiben.
- **Kein Neustart** ist für alles nötig, was diese Seite ändert, außer für ein Client-Geheimnis aus einer
  Umgebungsvariablen, die der Serverprozess noch nicht hat.
- **Ein Neustart ist nötig**, nachdem Sie `sso.properties` von Hand bearbeitet haben. `sso.user-store` und
  `sso.post-login-url` brauchen immer einen.
- Die Seite schreibt nur die Zeilen neu, die sie verwaltet, und lässt den Rest von `sso.properties` samt
  Kommentaren so, wie er ist: Dienstkonten, `sso.link`, Benutzer-, Token- und reservierte Namenseinstellungen,
  Entra `graph-groups`, `graph-host`, `admin-tenants` und `tenant-role-map`, Google `user-roles` und die
  Einstellungen für private Schlüssel bearbeiten Sie in der Datei.

---

## Keycloak

Keycloak ist der Anbieter, den Sie selbst betreiben können. Dieser Abschnitt zeigt deshalb eine vollständige
Einrichtung, von einem leeren Realm bis zu einer Person, die bei Helix angemeldet ist. Die Bilder stammen
von einem Test-Keycloak 26.

### 1. In Keycloak: Gruppen und Benutzer

1. Wählen Sie Ihren Realm (oben links). Hier heißt er *Example Corp*.
2. **Groups > Create group:** Legen Sie für jede Art von Helix-Benutzer eine Gruppe an, etwa
   `helix-admins`, `helix-authors` und `helix-readers`.

   ![Gruppen in Keycloak](images/keycloak-08-groups.png)

3. **Users >** ein Benutzer **> Groups > Join Group:** Fügen Sie Personen den Gruppen hinzu. Eine Person
   kann in mehreren sein.

   ![Die Gruppen eines Benutzers in Keycloak](images/keycloak-06-user-groups.png)

### 2. In Keycloak: Helix als Client registrieren

1. **Clients > Create client.** Lassen Sie **Client type** auf **OpenID Connect**. Geben Sie eine
   **Client ID** ein, etwa `helix-server`, und wenn Sie möchten einen **Name**. **Next**.

   ![Create client: General settings](images/keycloak-01-create-client.png)

2. **Capability config:** Schalten Sie **Client authentication** auf **On** (damit wird es ein
   vertraulicher Client mit Geheimnis). Lassen Sie **Standard flow** angehakt; lassen Sie **Direct access
   grants** und **Implicit flow** aus. **Next**.

   ![Create client: Capability config](images/keycloak-02-capability.png)

3. **Login settings:**
   - **Valid redirect URIs:** `https://<server>/pentaho/login/oauth2/code/keycloak` (die ID, die Sie am
     Ende in Helix verwenden). Wenn Personen Helix unter mehr als einer Adresse erreichen, fügen Sie jede
     hinzu.
   - **Valid post logout redirect URIs:** `https://<server>/pentaho/index.jsp`.
   - **Web origins:** `https://<server>`.

   Dann **Save**.

   ![Create client: Login settings](images/keycloak-03-login-settings.png)

4. Reiter **Credentials**: Lassen Sie **Client Authenticator** auf **Client Id and Secret**. Kopieren Sie
   das **Client Secret** (das Kopiersymbol); Sie brauchen es auf dem Helix-Server. **Regenerate** erzeugt
   ein neues; Helix braucht dann ebenfalls das neue.

   ![Der Reiter Credentials des Clients](images/keycloak-04-credentials.png)

5. Reiter **Client scopes** > **helix-server-dedicated** > **Configure a new mapper** (oder **Add mapper >
   By configuration**) > **Group Membership**:
   - **Name:** `groups`
   - **Token Claim Name:** `groups`
   - **Full group path:** **Off** (Helix erhält dann `helix-admins`, nicht `/helix-admins`; einfache Namen
     in der Rollenzuordnung passen in beiden Fällen)
   - **Add to ID token:** **On**

   **Save**.

   ![Der Group-Membership-Mapper](images/keycloak-05-groups-mapper.png)

Der **Aussteller** ist `https://<keycloak>/realms/<realm>`. Verwenden Sie für Keycloak eine Adresse, die
sowohl in den Browsern der Personen als auch auf dem Helix-Server funktioniert: Keycloak benennt seinen
Aussteller nach der Adresse, unter der es aufgerufen wird, und Helix lehnt Token jedes anderen Ausstellers
ab. Läuft Keycloak in einem Container, ist `localhost` im Container nicht das `localhost` des Helix-Servers.

### 3. Auf dem Helix-Server: das Geheimnis

Setzen Sie das Client-Geheimnis als Umgebungsvariable des Helix-Serverprozesses, zum Beispiel
`HELIX_SSO_KEYCLOAK_SECRET`, und starten Sie den Server einmal neu, damit er die Variable hat. (Oder wählen
Sie im nächsten Schritt **Geheimnis eingeben**; dann ist kein Neustart nötig.)

### 4. In Helix: den Anbieter hinzufügen

1. **Verwaltung > Single Sign-on > Identitätsanbieter hinzufügen.**
2. **Anbieter:** Keycloak. **ID:** `keycloak` (dieselbe wie in der Weiterleitungs-URI). **Beschriftung der
   Schaltfläche:** der Name Ihrer Organisation, etwa *Example Corp*.
3. **Keycloak-Adresse:** `https://<keycloak>` (ohne `/realms/…`). **Realm:** der Name des Realms, etwa
   `helix-demo`. Helix zeigt den Aussteller an, den es ermittelt.
4. **Verbindung testen:** Alle vier Prüfungen sollten bestanden werden.
5. **Client-ID:** `helix-server`. **Client-Geheimnis:** **Aus einer Umgebungsvariablen auf dem Server
   lesen**, `HELIX_SSO_KEYCLOAK_SECRET`.
6. **Fertig**.

   ![Keycloak im Bereich Identitätsanbieter hinzufügen](images/sso-provider-keycloak.png)

7. Öffnen Sie **Rollen** und fügen Sie für jede Gruppe eine Zeile hinzu: `helix-admins` → Administrator,
   `helix-authors` → Report Author und Power User, `helix-readers` → Business Analyst.
8. **Speichern**. „Single-Sign-on-Einstellungen gespeichert. Sie gelten ab der nächsten Anmeldung.“

Dasselbe in `sso.properties`:

```properties
sso.registrations=keycloak
sso.registration.keycloak.provider=keycloak
sso.registration.keycloak.display-name=Example Corp
sso.registration.keycloak.base-url=https://sso.example.com
sso.registration.keycloak.realm=helix-demo
sso.registration.keycloak.client-id=helix-server
sso.registration.keycloak.client-secret=env:HELIX_SSO_KEYCLOAK_SECRET
sso.registration.keycloak.scopes=openid,profile,email
sso.role-map.helix-admins=Administrator
sso.role-map.helix-authors=Report Author,Power User
sso.role-map.helix-readers=Business Analyst
```

(`issuer-uri=https://sso.example.com/realms/helix-demo` statt `base-url` und `realm` funktioniert auch.)

### 5. Die Anmeldung testen

1. Öffnen Sie in einem privaten Browserfenster `https://<server>/pentaho/Login`. Dort steht **Mit Example
   Corp anmelden**.
2. Wählen Sie die Schaltfläche und melden Sie sich bei Keycloak als Testperson an, die in `helix-authors`
   ist.
3. Sie landen auf **Start** in Helix, angemeldet als diese Person. Sie sieht, was ein Report Author und Power
   User sehen darf (keine **Verwaltung**).
4. Wählen Sie den Namen unten links und dann **Abmelden**: Sie sehen „Sie haben sich abgemeldet.“, und wenn
   Sie erneut **Mit Example Corp anmelden** wählen, fragt Keycloak wieder nach dem Passwort.
5. In `tomcat/logs/pentaho.log` hat eine abgelehnte Anmeldung eine Zeile, die mit `SSO sign-in through
   'keycloak' refused:` beginnt, mit dem Grund.

### Keycloak: Benutzer und Rollen

- **Benutzername:** der **Username** in Keycloak (`preferred_username`).
- **Gruppen:** die Gruppen, die der Mapper sendet. Mit **Full group path** an erhält Helix
  `/parent/helix-admins`; ein einfacher Schlüssel in der Rollenzuordnung (`helix-admins`) passt weiterhin auf
  den letzten Teil, und ein Schlüssel, der mit `/` beginnt, passt nur auf genau diesen Pfad.
- Keycloak-*Rollen* statt Gruppen: Fügen Sie einen Mapper **User Realm Role** mit dem Token-Claim-Namen
  `roles` hinzu und setzen Sie **Gruppen-Claim** (Erweitert) auf `roles`. Verschachtelte Claims
  funktionieren auch: `realm_access.roles`.

### Keycloak: häufige Fehler

| Was Sie sehen | Ursache und Lösung |
| --- | --- |
| Keycloak: „We are sorry… Invalid parameter: redirect_uri“ | Die Weiterleitungs-URI steht nicht in **Valid redirect URIs** oder weicht ab (http/https, Host, Port, ID, ein abschließendes `/`). Kopieren Sie sie aus dem Helix-Bereich. ![Invalid parameter: redirect_uri](images/keycloak-error-redirect-uri.png) |
| „Die Anmeldung per Single Sign-on war nicht möglich“ für alle, direkt nach Keycloak | Das Client-Geheimnis ist falsch oder wurde neu erzeugt. Das Keycloak-Log meldet `invalid_client_credentials`. Tragen Sie das neue Geheimnis ein. |
| „Die Anmeldung über … ist gerade nicht verfügbar“ | Helix erreicht Keycloak unter der Ausstelleradresse nicht, oder der Realm-Name ist falsch. Verwenden Sie **Verbindung testen**. |
| Alle erhalten nur die Standardrolle | Kein Gruppen-Mapper, **Add to ID token** aus oder ein anderer Claim-Name. Prüfen Sie den Mapper. |
| Gruppen kommen als `/helix-admins` an | **Full group path** ist an. Schalten Sie es aus, oder lassen Sie es: Einfache Schlüssel passen weiterhin. |
| Alle werden abgelehnt, nachdem der Realm neu angelegt wurde | Ein neuer Realm gibt allen neue IDs, und ihre Helix-Namen sind noch an die alten gebunden (`belongs to another account at the identity provider` im Log). Entfernen Sie die betroffenen SSO-Benutzer unter **Verwaltung > Benutzer > Single-Sign-on-Benutzer**. |
| Die Abmeldung führt auf eine Keycloak-Seite „You are logged out“ | **Valid post logout redirect URIs** enthält nicht `https://<server>/pentaho/index.jsp`. |

---

## Okta

Schritte nach der Okta-Dokumentation für die Okta Admin Console (Workforce Identity Cloud).

### 1. In Okta: die App-Integration erstellen

1. **Applications and Resources > Applications > Create App Integration** (ältere Konsolen: **Applications >
   Applications**).
2. **Sign-in method:** **OIDC - OpenID Connect**. **Application type:** **Web Application**. **Next**.

   > Screenshot needed: Okta-Dialog „Create a new app integration“ mit ausgewähltem OIDC - OpenID Connect und Web Application.

3. **General Settings:**
   - **App integration name:** Helix.
   - **Grant type:** **Authorization Code** (standardmäßig angehakt).
   - **Sign-in redirect URIs:** `https://<server>/pentaho/login/oauth2/code/okta`.
   - **Sign-out redirect URIs:** `https://<server>/pentaho/index.jsp`.
4. **Assignments:** **Limit access to selected groups**, und wählen Sie die Gruppen, die Helix verwenden
   dürfen (oder erlauben Sie es allen). **Save**.

   > Screenshot needed: Okta „New Web App Integration“, General Settings mit den beiden Weiterleitungs-URIs und Assignments.

5. Kopieren Sie auf dem Reiter **General** der App unter **Client Credentials** die **Client ID** und das
   **Client secret**. Lassen Sie **Client authentication** auf **Client secret** (oder **Public key / Private
   key** für einen privaten Schlüssel; siehe
   [das Administratorhandbuch](admin-guide.de.md#ein-privater-schlüssel-statt-eines-client-geheimnisses)).

   > Screenshot needed: Reiter General der Okta-App, Abschnitt Client Credentials (Geheimnis verborgen).

6. Personen und Gruppen, die Helix verwenden sollen, müssen der App **zugewiesen** sein (Reiter
   **Assignments**).

### 2. In Okta: Gruppen senden

Der Weg hängt vom **Autorisierungsserver** ab, den Sie verwenden:

- **Ein eigener Autorisierungsserver** (zum Beispiel `default`; Aussteller
  `https://<your-okta-domain>/oauth2/default`): **Security > API > Authorization Servers >** `default` **>
  Claims > Add Claim**:
  - **Name:** `groups`
  - **Include in token type:** **ID Token**, **Always**
  - **Value type:** **Groups**
  - **Filter:** **Starts with** `helix-` (oder **Matches regex** `.*` für alle Gruppen; halten Sie die Liste
    kurz)
  - **Create**. Die **Access Policies** des Servers brauchen eine Regel, die die Helix-App zulässt.

  > Screenshot needed: Okta-Dialog „Add Claim“ des Autorisierungsservers für den Gruppen-Claim.

- **Der Org-Autorisierungsserver** (Aussteller `https://<your-okta-domain>`): auf dem Reiter **Sign On** der
  App **OpenID Connect ID Token > Edit**: **Group claim type** **Filter**, **Group claims filter** `groups`
  **Starts with** `helix-`. **Save**. Fügen Sie in Helix außerdem `groups` zu den **Bereiche (Scopes)**
  hinzu: `openid, profile, email, groups`.

  > Screenshot needed: Reiter Sign On der Okta-App, Abschnitt OpenID Connect ID Token mit dem Filter für den Gruppen-Claim.

### 3. In Helix

**Verwaltung > Single Sign-on > Identitätsanbieter hinzufügen**, **Anbieter:** Okta.

![Okta im Bereich Identitätsanbieter hinzufügen](images/sso-provider-okta.png)

| Feld | Wert |
| --- | --- |
| ID | `okta` |
| Beschriftung der Schaltfläche | der Name Ihrer Organisation |
| Domain | Ihre Okta-Domain, etwa `example.okta.com` (oder Ihre eigene Domain), ohne `https://` |
| Autorisierungsserver | `default` (oder die ID Ihres eigenen Servers); leer für den Org-Autorisierungsserver |
| Client-ID / Client-Geheimnis | vom Reiter **General** der App |

Ordnen Sie Ihre Okta-Gruppennamen unter **Rollen** zu, dann **Speichern**. In der Datei:

```properties
sso.registrations=okta
sso.registration.okta.provider=okta
sso.registration.okta.display-name=Example Corp
sso.registration.okta.domain=example.okta.com
sso.registration.okta.authorization-server=default
sso.registration.okta.client-id=<client id>
sso.registration.okta.client-secret=env:HELIX_SSO_OKTA_SECRET
sso.registration.okta.role-map.helix-admins=Administrator
sso.registration.okta.role-map.helix-authors=Report Author
```

**Benutzer und Rollen:** Der Benutzername ist Oktas `preferred_username`, meist der Okta-Benutzername der
Person (eine E-Mail-Adresse). Die Gruppen sind die Okta-Gruppennamen, die der Claim durchlässt.

**Test:** **Verbindung testen** wird bestanden; melden Sie sich dann in einem privaten Fenster als
zugewiesene Testperson an und prüfen Sie, ob sie die Rollen ihrer Gruppen erhält.

### Okta: häufige Fehler

| Was Sie sehen | Ursache und Lösung |
| --- | --- |
| Okta: „400 Bad Request: The 'redirect_uri' parameter must be a Login redirect URI in the client app settings“ | Die Weiterleitungs-URI steht nicht genau so in **Sign-in redirect URIs** (Groß-/Kleinschreibung, abschließendes `/`, Port, ID). |
| Okta: „User is not assigned to the client application.“ | Weisen Sie die Person oder eine ihrer Gruppen der App zu. |
| Alle erhalten nur die Standardrolle | Der Gruppen-Claim liegt auf dem falschen Autorisierungsserver (Reiter **Sign On** der App = Org-Server; **Security > API** = eigener Server), steht nur im Zugriffstoken, oder der Filter passt nicht. Beim Org-Server fügen Sie `groups` zu den **Bereiche (Scopes)** hinzu. |
| „Die Anmeldung über … ist gerade nicht verfügbar“, oder der Test meldet, dass der Aussteller nicht übereinstimmt | **Autorisierungsserver** in Helix passt nicht dazu, wo die App verwendet wird: `default` ergibt `/oauth2/default`; leer ergibt den Org-Server. |
| „Die Anmeldung per Single Sign-on war nicht möglich“ für alle, direkt nach Okta (Okta protokolliert `invalid_client`) | Falsches Client-Geheimnis, oder **Client authentication** ist nicht **Client secret**. |
| Okta: „Policy evaluation failed“ oder keine Regel passt | Der eigene Autorisierungsserver hat keine Regel in einer Access Policy für die Helix-App. |

---

## Microsoft Entra ID (Azure AD)

Schritte nach der Microsoft-Dokumentation für das Microsoft Entra Admin Center.

### 1. In Entra: die Anwendung registrieren

1. **Entra ID > App registrations > New registration.**
2. **Name:** Helix. **Supported account types:**
   - **Single tenant only** (Ihre eigene Organisation): empfohlen.
   - **Multiple Entra ID tenants**: nur, wenn sich Personen aus anderen Organisationen anmelden müssen (siehe
     [mehrere Mandanten](#mehrere-entra-mandanten)).
3. **Redirect URI:** Plattform **Web**, `https://<server>/pentaho/login/oauth2/code/entra`. **Register**.

   > Screenshot needed: Entra-Seite „Register an application“ mit Name, Supported account types und der Web-Weiterleitungs-URI.

4. Kopieren Sie unter **Overview** die **Application (client) ID** und die **Directory (tenant) ID**.

   > Screenshot needed: Overview der Entra-App mit Application (client) ID und Directory (tenant) ID (Werte unkenntlich gemacht).

5. **Authentication** (Reiter **Redirect URI configuration**, **Add Redirect URI**, **Web**): Fügen Sie auch
   `https://<server>/pentaho/index.jsp` als Weiterleitungs-URI hinzu. Entra prüft die Adresse, zu der es nach
   der Abmeldung zurückkehrt, anhand dieser Liste.
6. **Certificates & secrets > Client secrets > New client secret:** eine Beschreibung und ein Ablaufdatum,
   **Add**. Kopieren Sie sofort den **Value** (nicht die *Secret ID*); Entra zeigt ihn nie wieder an. Notieren
   Sie das Ablaufdatum: Wenn das Geheimnis abläuft, funktioniert die Anmeldung nicht mehr. (Microsoft
   empfiehlt für den Produktivbetrieb ein Zertifikat: **Certificates > Upload certificate**; siehe
   [das Administratorhandbuch](admin-guide.de.md#ein-privater-schlüssel-statt-eines-client-geheimnisses).)

   > Screenshot needed: Entra Certificates & secrets, Bereich New client secret.

7. **Token configuration > Add groups claim:** Haken Sie **Security groups** an (oder **Groups assigned to
   the application**, was die Liste in großen Organisationen kurz hält). Lassen Sie unter **ID** die
   Einstellung **Group ID**. **Add**.

   > Screenshot needed: Entra Token configuration, Bereich „Edit groups claim“.

8. **API permissions:** `User.Read` ist standardmäßig vorhanden. Wenn Ihre Organisation Personen nicht
   selbst zustimmen lässt, wählen Sie **Grant admin consent for &lt;tenant&gt;**.
9. Optional, um nur einige Personen zuzulassen: **Entra ID > Enterprise apps >** Helix **> Properties >
   Assignment required? Yes**, dann **Users and groups > Add user/group**.

### 2. In Helix

**Verwaltung > Single Sign-on > Identitätsanbieter hinzufügen**, **Anbieter:** Microsoft Entra ID.

![Microsoft Entra ID im Bereich Identitätsanbieter hinzufügen](images/sso-provider-entra.png)

| Feld | Wert |
| --- | --- |
| ID | `entra` |
| Verzeichnis-ID (Mandanten-ID) | die Mandanten-ID oder eine bestätigte Domain des Mandanten; `organizations` oder `common` für mehrere Organisationen |
| Authority-Host | leer; `login.microsoftonline.us` (US Government) oder `login.partner.microsoftonline.cn` (China) für eine nationale Cloud |
| Client-ID | die Application (client) ID |
| Client-Geheimnis | der **Value** des Geheimnisses |

In der Datei:

```properties
sso.registrations=entra
sso.registration.entra.provider=entra
sso.registration.entra.display-name=Microsoft
sso.registration.entra.tenant=<directory (tenant) id>
sso.registration.entra.client-id=<application (client) id>
sso.registration.entra.client-secret=env:HELIX_SSO_ENTRA_SECRET
sso.registration.entra.role-map.<group object id>=Administrator
```

### Entra: Benutzer und Rollen

- **Benutzername:** `preferred_username`, also der **UPN** der Person (`alex.morgan@example.com`). Wenn Ihre
  Benutzer in Helix heute kurze Namen haben, siehe [bestehende Konten](#bestehende-lokale-konten). Verwenden
  Sie bei Entra nicht `email` als Benutzernamen: Entra bestätigt sie nicht, daher lehnt Helix sie ab, es sei
  denn, **E-Mail-Adressen akzeptieren, die der Anbieter nicht bestätigt hat** ist an.
- **Gruppen:** Entra sendet **Objekt-IDs** (GUIDs) der Gruppen, keine Namen. Tragen Sie die Objekt-ID in der
  Spalte **Gruppe beim Identitätsanbieter** ein. Um stattdessen Namen zu sehen, legen Sie in der
  App-Registrierung **App roles** an, weisen Sie sie Gruppen zu und setzen Sie **Gruppen-Claim** (Erweitert)
  auf `roles`: Ordnen Sie dann die **Value**-Werte der App-Rollen zu.
- **Mehr als 200 Gruppen:** Entra lässt die Gruppen dann weg („Overage“), und die Person erhält nur die
  Standardrolle. Verwenden Sie **Groups assigned to the application** oder App-Rollen, oder lassen Sie Helix
  die Gruppen aus Microsoft Graph lesen: `sso.registration.entra.graph-groups=true` in der Datei (und **Grant
  admin consent** für `User.Read`). Siehe
  [Gruppen aus Microsoft Graph lesen](admin-guide.de.md#gruppen-aus-microsoft-graph-lesen).
- **Umbenannte Personen** behalten ihr Helix-Konto: Helix erkennt Entra-Benutzer an Mandant und Objekt-ID,
  nicht am Namen.

### Mehrere Entra-Mandanten

Mit der **Verzeichnis-ID (Mandanten-ID)** `organizations` (oder `common`) könnten Personen aus jeder
Organisation Ihre Anmeldung erreichen. Sie müssen daher angeben, welche sich anmelden dürfen:

- **Zulässige Mandanten:** die Mandanten-IDs, durch Kommas getrennt (Pflicht). `*` lässt jede Organisation
  zu; verwenden Sie das nur mit Absicht.
- **Benutzernamen nach Mandant:** Bei mehr als einem zulässigen Mandanten listen Sie die Domains der
  Benutzernamen auf, die zu jedem Mandanten gehören (`example.com` → Ihr Mandant, `partner.example` → der des
  Partners). Ein neuer Name in einer anderen Domain wird abgelehnt, es sei denn, **Neue Benutzernamen in
  anderen Domains akzeptieren** ist an.
- **Administratorrollen** aus der gemeinsamen Rollenzuordnung zählen nur für Mandanten, die in
  `sso.registration.entra.admin-tenants=<your tenant id>` (in der Datei) stehen. Ohne diese Zeile erhält
  niemand, der sich über Entra anmeldet, eine Administratorrolle. Ein Mandant kann eine eigene
  Rollenzuordnung haben: `sso.registration.entra.tenant-role-map.<tenant id>.<group>=<roles>`.

Einzelheiten: [Rollen aus mehreren Mandanten](admin-guide.de.md#rollen-aus-mehreren-mandanten).

### Entra: testen

**Verbindung testen** wird bestanden. Melden Sie sich dann in einem privaten Fenster als Testperson an. Die
Log-Zeile `SSO sign-in through 'entra'` zeigt Ablehnungen; `Entra group overage` zeigt eine Person mit zu
vielen Gruppen.

### Entra: häufige Fehler

| Was Sie sehen | Ursache und Lösung |
| --- | --- |
| Microsoft: **AADSTS50011** „The redirect URI … does not match the redirect URIs configured for the application“ | Fügen Sie die genaue Weiterleitungs-URI unter **Authentication** (Plattform Web) hinzu. Änderungen können einige Minuten dauern. |
| Microsoft: **AADSTS7000215** „Invalid client secret is provided.“ | Sie haben die ID des Geheimnisses statt seines **Value** verwendet, oder das falsche Geheimnis. Erstellen Sie ein neues. |
| Microsoft: **AADSTS7000222** „The provided client secret keys are expired.“ | Erstellen Sie ein neues Geheimnis und tragen Sie es in Helix ein, bevor das alte abläuft. |
| Microsoft: **AADSTS50105** „The signed in user isn't assigned to a role for the signed in app.“ | **Assignment required?** ist an: Weisen Sie die Person oder ihre Gruppe zu. |
| Microsoft: **AADSTS700016** „Application … was not found in the directory“ | Falsche **Verzeichnis-ID (Mandanten-ID)** oder **Client-ID**. |
| Microsoft: **AADSTS65001** (Zustimmung) | **Grant admin consent** unter **API permissions**. |
| Nur die Standardrolle | Kein Gruppen-Claim, die Rollenzuordnung verwendet Namen statt Objekt-IDs, oder mehr als 200 Gruppen. |
| „Die Anmeldung per Single Sign-on war nicht möglich“ für neue Personen aus einem anderen Mandanten | Ihr Mandant steht nicht in **Zulässige Mandanten**, oder nichts in **Benutzernamen nach Mandant** ordnet ihre Domain ihrem Mandanten zu. |
| Administratoren aus Entra haben ihre Administratorrolle verloren | Mehrere Mandanten sind zulässig, und Ihrer steht nicht in `admin-tenants`. |

---

## Google

Schritte nach der Google-Dokumentation für die Google Cloud Console (**Google Auth Platform**). Nur für
Mitarbeitende brauchen Sie **Google Workspace**.

### 1. In Google Cloud: Zustimmungsbildschirm und Client

1. Wählen (oder erstellen) Sie in der Google Cloud Console ein Projekt und öffnen Sie **Google Auth
   Platform**. Ist noch keine App registriert, fordert Google Sie auf, eine einzurichten.
2. **Branding:** **App name** (Helix), **User support email**, **Developer contact information**.
3. **Audience:** **User type** **Internal**: Nur Konten Ihrer Google-Workspace-Organisation können sich
   anmelden. (**External** ist für Personen außerhalb davon; dann entscheiden die **Zulässigen Domains** in
   Helix.)

   > Screenshot needed: Google Auth Platform, Seite Audience mit User type Internal.

4. **Data access:** Fügen Sie die Scopes `openid`, `.../auth/userinfo.email` und
   `.../auth/userinfo.profile` hinzu.
5. **Clients > Create client:** **Application type** **Web application**, ein Name und unter **Authorized
   redirect URIs** `https://<server>/pentaho/login/oauth2/code/google`. **Create**.

   > Screenshot needed: Google Auth Platform „Create OAuth client ID“ mit Web application und der autorisierten Weiterleitungs-URI.

6. Kopieren Sie jetzt die **Client ID** und das **Client secret**: Google zeigt das vollständige Geheimnis
   nur einmal. Änderungen können einige Minuten brauchen, bis sie wirken.

   > Screenshot needed: Google-Dialog zum erstellten OAuth-Client (Client-ID und Geheimnis unkenntlich gemacht).

### 2. In Helix

**Anbieter:** Google. Für den Anbieter ist sonst nichts auszufüllen: Der Aussteller ist immer
`https://accounts.google.com`.

![Google im Bereich Identitätsanbieter hinzufügen](images/sso-provider-google.png)

| Feld | Wert |
| --- | --- |
| ID | `google` |
| Client-ID | `<number>-<…>.apps.googleusercontent.com` |
| Client-Geheimnis | aus Schritt 6 |
| **Zulässige Domains** | **Pflicht:** Ihre Google-Workspace-Domains, etwa `example.com` |

```properties
sso.registrations=google
sso.registration.google.provider=google
sso.registration.google.display-name=Google
sso.registration.google.client-id=<client id>.apps.googleusercontent.com
sso.registration.google.client-secret=env:HELIX_SSO_GOOGLE_SECRET
sso.registration.google.allowed-domains=example.com
```

### Google: Benutzer und Rollen

- **Benutzername:** die bestätigte E-Mail-Adresse (`alex.morgan@example.com`).
- **Zulässige Domains ist Pflicht**, weil alle Google-Konten denselben Aussteller haben. Nur Konten, die
  **von** einer dieser Google-Workspace-Domains **verwaltet** werden, dürfen sich anmelden (Helix prüft den
  Workspace, nicht die Adresse). **Ein privates Google-Konto wird abgelehnt, selbst mit einer Adresse in
  Ihrer Domain.** `gmail.com` in der Liste lässt private Gmail-Konten zu; `*` lässt jedes Google-Konto zu.
- **Google sendet keine Gruppen.** Jeder Google-Benutzer erhält **Jede Single-Sign-on-Person erhält**
  (Standard Authenticated) und nichts weiter. Um namentlich genannten Personen mehr Rollen zu geben, fügen
  Sie der Datei Zeilen hinzu und starten Sie dann neu:

  ```properties
  sso.registration.google.user-roles.gina@example.com=Report Author,Power User
  ```

  Die Rolle Administrator lässt sich so nicht vergeben. Einzelheiten:
  [Rollen für namentlich genannte Google-Benutzer](admin-guide.de.md#rollen-für-namentlich-genannte-google-benutzer).
- **Abmelden** in Helix meldet Personen nicht bei Google ab: Google bietet keine Abmeldung für andere Sites
  an.

### Google: testen

Melden Sie sich in einem privaten Fenster mit einem Firmenkonto an: Es funktioniert. Versuchen Sie es dann
mit einem privaten Gmail-Konto: Es erhält „Dieses Google-Konto kann hier nicht verwendet werden. Melden Sie
sich mit Ihrem Firmenkonto an.“

### Google: häufige Fehler

| Was Sie sehen | Ursache und Lösung |
| --- | --- |
| Google: „Error 400: redirect_uri_mismatch“ | Die Weiterleitungs-URI steht nicht genau so in **Authorized redirect URIs**. |
| Google: „Error 403: org_internal“ | **User type** ist Internal, und das Konto der Person liegt außerhalb Ihrer Organisation. |
| „Dieses Google-Konto kann hier nicht verwendet werden…“ | Ein privates Konto oder eines aus einem Workspace, der nicht in **Zulässige Domains** steht. Das Log meldet `is a personal Google account` oder nennt den Workspace: Fügen Sie diese Domain hinzu, wenn es Ihre ist. |
| Speichern meldet „Google braucht mindestens eine zulässige Domain, oder * für jedes Google-Konto.“ | Füllen Sie **Zulässige Domains** aus. |
| Nur die Standardrolle | Erwartet: Google sendet keine Gruppen. Verwenden Sie Einträge `user-roles` oder einen Anbieter, der Gruppen sendet. |
| „Die Anmeldung per Single Sign-on war nicht möglich“ für alle (Google: `invalid_client`) | Falsches oder rotiertes Client-Geheimnis; Google zeigt ein Geheimnis nur einmal, erstellen Sie also ein neues. |

---

## Amazon Cognito

Schritte nach der Amazon-Dokumentation für Cognito-User-Pools in der AWS-Konsole.

### 1. In Cognito: Domain, App-Client und Gruppen

1. **Amazon Cognito > User pools >** Ihr Pool (oder **Create user pool**). Notieren Sie die **User pool ID**,
   etwa `eu-west-1_AbCdEf123`.
2. **Domain:** Hat der Pool keine, fügen Sie eine **Cognito domain** (oder Ihre eigene Domain) hinzu und
   wählen Sie **Managed login** (oder die klassische Hosted UI). Bei Managed Login weisen Sie dem App-Client
   einen Stil zu.
3. **App clients > Create app client:**
   - **Application type:** **Traditional web application** (sie hat ein Client-Geheimnis).
   - **Name:** Helix.
   - **Return URL:** `https://<server>/pentaho/login/oauth2/code/cognito`.
   - **Create app client**.

   > Screenshot needed: Cognito „Set up resources for your application“ mit Traditional web application und der Return URL.

4. Auf dem Reiter **Login pages** des App-Clients **Edit**:
   - **Allowed callback URLs:** `https://<server>/pentaho/login/oauth2/code/cognito`.
   - **Allowed sign-out URLs:** `https://<server>/pentaho/index.jsp`.
   - **OAuth 2.0 grant types:** **Authorization code grant**.
   - **OpenID Connect scopes:** `openid`, `email`, `profile`.

   > Screenshot needed: Cognito-App-Client Login pages, Edit managed login pages configuration.

5. Kopieren Sie **Client ID** und **Client secret** von der Seite des App-Clients. Hat die Konsole das
   Geheimnis im AWS Secrets Manager mit automatischer Rotation abgelegt, schalten Sie die Rotation aus oder
   aktualisieren Sie Helix jedes Mal: Helix hält ein einziges Geheimnis.
6. **Groups > Create group** für jede Art von Helix-Benutzer, und **Add users to this group**.

   > Screenshot needed: Cognito-Seite Groups mit den Helix-Gruppen.

### 2. In Helix

**Anbieter:** Amazon Cognito.

![Amazon Cognito im Bereich Identitätsanbieter hinzufügen](images/sso-provider-cognito.png)

| Feld | Wert |
| --- | --- |
| ID | `cognito` |
| User-Pool-ID | `eu-west-1_AbCdEf123` (sie muss wie `<region>_<id>` aussehen) |
| Region | leer: wird aus der Pool-ID entnommen |
| Client-ID / Client-Geheimnis | vom App-Client |

```properties
sso.registrations=cognito
sso.registration.cognito.provider=cognito
sso.registration.cognito.display-name=Company sign-in
sso.registration.cognito.user-pool-id=eu-west-1_AbCdEf123
sso.registration.cognito.client-id=<app client id>
sso.registration.cognito.client-secret=env:HELIX_SSO_COGNITO_SECRET
sso.registration.cognito.role-map.helix-admins=Administrator
```

### Cognito: Benutzer und Rollen

- **Benutzername:** `cognito:username` (der Benutzername im Pool).
- **Gruppen:** `cognito:groups`, die Cognito-Gruppennamen. Ordnen Sie sie unter **Rollen** zu.
- **Abmelden** in Helix beendet die Cognito-Sitzung nicht: Die Abmeldung von Cognito ist keine
  OpenID-Connect-Abmeldung.

### Cognito: testen

**Verbindung testen** wird bestanden (der Test liest `https://cognito-idp.<region>.amazonaws.com/<pool id>`,
nicht Ihre Login-Domain). Melden Sie sich dann als Testbenutzer an, der in einer Gruppe ist.

### Cognito: häufige Fehler

| Was Sie sehen | Ursache und Lösung |
| --- | --- |
| Cognito: `redirect_mismatch` | Die Weiterleitungs-URI steht nicht genau so in **Allowed callback URLs**. |
| Cognito: `unauthorized_client` | **Authorization code grant** ist für den App-Client nicht eingeschaltet. |
| Cognito: `invalid_scope` | Ein Scope, den Helix anfordert (`openid`, `profile`, `email`), ist für den App-Client nicht erlaubt. |
| Die Login-Seite lädt nicht | Der Pool hat keine Domain, oder der App-Client hat keinen Managed-Login-Stil. |
| „Die Anmeldung per Single Sign-on war nicht möglich“ für alle | Falsches Geheimnis, der App-Client hat kein Geheimnis (legen Sie ihn als **Traditional web application** neu an), oder das Geheimnis wurde rotiert. |
| Speichern meldet „user-pool-id must look like <region>_<id>“ | Kopieren Sie die **User pool ID**, nicht den Namen oder die ARN des Pools. |

---

## Auth0

Schritte nach der Auth0-Dokumentation für das Auth0 Dashboard.

### 1. In Auth0

1. **Applications > Applications > Create Application:** ein Name, **Regular Web Applications**, **Create**.
2. Reiter **Settings**:
   - Notieren Sie **Domain**, **Client ID** und **Client Secret**.
   - **Allowed Callback URLs:** `https://<server>/pentaho/login/oauth2/code/auth0`.
   - **Allowed Logout URLs:** `https://<server>/pentaho/index.jsp`.
   - **Save Changes**.

   > Screenshot needed: Reiter Settings der Auth0-Anwendung mit Allowed Callback URLs und Allowed Logout URLs.

3. Reiter **Credentials**: **Authentication Method** **Client Secret (Post)** oder **Client Secret (Basic)**.
4. **Gruppen:** Auth0 sendet standardmäßig keine. **Actions > Library > Create Action > Create Custom
   Action**, Trigger **Login / Post Login**, mit:

   ```js
   exports.onExecutePostLogin = async (event, api) => {
     api.idToken.setCustomClaim('https://helix.example.com/groups', event.authorization?.roles || []);
   };
   ```

   **Deploy**, dann fügen Sie sie unter **Actions > Triggers > post-login** (oder **Flows > Login**) hinzu
   und wählen **Apply**.

   > Screenshot needed: Auth0-Editor für die Post-Login-Action mit dem eigenen Claim.

### 2. In Helix

**Anbieter:** Auth0. **Domain:** `example.eu.auth0.com` (oder Ihre eigene Domain). Unter **Erweitert**,
**Gruppen-Claim:** `https://helix.example.com/groups` (genau der Claim-Name aus der Action).

![Auth0 im Bereich Identitätsanbieter hinzufügen](images/sso-provider-auth0.png)

```properties
sso.registrations=auth0
sso.registration.auth0.provider=auth0
sso.registration.auth0.domain=example.eu.auth0.com
sso.registration.auth0.client-id=<client id>
sso.registration.auth0.client-secret=env:HELIX_SSO_AUTH0_SECRET
sso.registration.auth0.groups-claim=https://helix.example.com/groups
```

**Benutzer und Rollen:** Der Benutzername ist die **bestätigte E-Mail-Adresse**; die Gruppen sind die
Auth0-Rollennamen, die die Action sendet.

### Auth0: häufige Fehler

| Was Sie sehen | Ursache und Lösung |
| --- | --- |
| Auth0: „Callback URL mismatch“ | Fügen Sie die genaue Weiterleitungs-URI zu **Allowed Callback URLs** hinzu. |
| Die Abmeldung bleibt bei Auth0 stehen | Fügen Sie `https://<server>/pentaho/index.jsp` zu **Allowed Logout URLs** hinzu. |
| Nur die Standardrolle | Die Action ist nicht bereitgestellt oder nicht im Login-Ablauf, oder der **Gruppen-Claim** in Helix weicht vom Claim-Namen ab. |
| „Die Anmeldung per Single Sign-on war nicht möglich“ (Log: `has not verified the email address`) | Die E-Mail-Adresse der Person ist bei Auth0 nicht bestätigt. |
| Der Test meldet, dass der Aussteller nicht übereinstimmt | Geben Sie nur die Domain an: Helix ergänzt `https://` und das abschließende `/` selbst. |

---

## Jeder andere OpenID-Connect-Anbieter

Ping, OneLogin, JumpCloud, IBM Security Verify, Salesforce, GitLab und andere funktionieren, solange sie
OpenID Connect unterstützen. Anbieter, die nur OAuth 2.0 beherrschen (zum Beispiel GitHub), werden nicht
unterstützt.

1. Legen Sie beim Anbieter eine OpenID-Connect-Anwendung vom Typ **Web** mit den Werten aus
   [So funktioniert Single Sign-on in Helix](#so-funktioniert-single-sign-on-in-helix) an, und fügen Sie dem
   ID-Token einen Gruppen-Claim hinzu.
2. In Helix: **Anbieter:** Anderer OpenID-Connect-Anbieter. **Aussteller-URL:** die Adresse, unter der das
   Discovery-Dokument des Anbieters liegt, ohne `/.well-known/openid-configuration`, genau so, wie der
   Anbieter sich selbst nennt.
3. Benennt der Anbieter Benutzer oder Gruppen mit anderen Claims, setzen Sie **Benutzernamen-Claim** und
   **Gruppen-Claim** unter **Erweitert**.

![Ein anderer OpenID-Connect-Anbieter](images/sso-provider-oidc.png)

```properties
sso.registrations=company
sso.registration.company.display-name=Company sign-in
sso.registration.company.issuer-uri=https://idp.example.com
sso.registration.company.client-id=helix-server
sso.registration.company.client-secret=env:HELIX_SSO_SECRET
```

---

## Mehrere Identitätsanbieter gleichzeitig

Sie können beliebig viele Anbieter hinzufügen; jeder erhält eine eigene Schaltfläche **Mit … anmelden**. Die
Schaltflächen erscheinen in der Reihenfolge, in der der Server sie registriert; sie kann von der Reihenfolge
in den Einstellungen abweichen.

![Zwei Anbieter auf der Anmeldeseite](images/signin-two-providers.png)

- **Geben Sie jedem eigene Rollenzeilen.** Wählen Sie unter **Rollen** für jede Zeile den **Anbieter**. Ein
  Anbieter mit eigenen Zeilen verwendet nur diese. Mit Zeilen für **Alle Anbieter** erhält jeder Anbieter,
  der eine Gruppe dieses Namens sendet, diese Rollen, und die Seite warnt: „… verwenden die Zeilen für alle
  Anbieter, daher kann jeder von ihnen diese Rollen vergeben, indem er eine Gruppe dieses Namens sendet.
  Wählen Sie für jede Zeile einen Anbieter, um sie zu trennen.“

  ![Zeilen, die alle Anbieter teilen: eine Warnung](images/sso-roles-shared-warning.png)

  ![Zeilen je Anbieter](images/sso-roles-per-provider.png)

  In der Datei ist das `sso.registration.<id>.role-map.<group>=…` statt `sso.role-map.<group>=…`.
- **Benutzernamen dürfen nicht kollidieren.** Ein Benutzername gehört zu dem Anbieterkonto, das ihn zuerst
  verwendet hat; derselbe Name von einem anderen Anbieter wird abgelehnt.
- **Blenden Sie einen Anbieter aus**, indem Sie **Bei der Anmeldung anzeigen** ausschalten: Er funktioniert
  weiter unter `https://<server>/pentaho/oauth2/authorization/<id>`.
- **Direkt zum Identitätsanbieter weiterleiten** funktioniert nur, wenn genau ein Anbieter angezeigt wird.

## Lokale Administratoranmeldung neben SSO

Lokale Helix-Konten (und LDAP- oder Datenbankbenutzer, falls Ihr Server sie verwendet) funktionieren neben
SSO weiter:

- Auf der Anmeldeseite öffnet **Stattdessen mit Passwort anmelden** das Passwortformular.
- `https://<server>/pentaho/Login?local=1` zeigt immer das Passwortformular („Mit Passwort anmelden — Für
  lokale Konten, etwa das des Administrators.“), auch wenn **Direkt zum Identitätsanbieter weiterleiten** an
  ist. **Zurück zu Single Sign-on** kehrt zur normalen Seite zurück. Setzen Sie ein Lesezeichen auf diese
  Adresse: Sie ist Ihr **Notfallzugang**, wenn der Identitätsanbieter ausgefallen oder falsch konfiguriert
  ist.

  ![Die Anmeldeseite nur mit Passwort](images/signin-local.png)

- `sso.reserved-user-names` (Standard `admin`) listet Namen auf, als die sich SSO nie anmelden darf.
  **Tragen Sie den Namen Ihres Notfallkontos ein** (in der Datei), damit niemand beim Identitätsanbieter ihn
  übernehmen kann. Der eigene Name des Repository-Administrators wird immer abgelehnt.
- 10 fehlgeschlagene Passwortanmeldungen von einer Adresse innerhalb von 24 Stunden sperren das
  Passwortformular für diese Adresse: „Zu viele fehlgeschlagene Anmeldungen…“. Ein Neustart des Servers
  hebt die Sperre auf.

## Wer sich anmelden darf: zulässige Domains und Mandanten

Standardmäßig darf **jede Person, die der Identitätsanbieter anmeldet**, Helix verwenden. Um das
einzuschränken:

1. **Beim Identitätsanbieter** (am besten): Weisen Sie der Helix-App nur die richtigen Personen oder Gruppen
   zu (Okta Assignments, Entra **Assignment required?**, Google Audience Internal, Keycloak-Realm-
   Mitgliedschaft).
2. **Zulässige Domains** in Helix: nur Personen, deren **bestätigte** E-Mail-Domain aufgeführt ist. Pflicht
   für Google; dort ist der Google Workspace gemeint, der das Konto verwaltet.
3. **Zulässige Mandanten** (Entra): nur diese Mandanten-IDs.
4. **E-Mail-Adressen akzeptieren, die der Anbieter nicht bestätigt hat:** standardmäßig aus. Ist es aus,
   zählt eine unbestätigte E-Mail-Adresse nicht für **Zulässige Domains**, und ein Benutzername aus `email`
   muss bestätigt sein.

Personen, die diese Regeln ablehnen, sehen „Die Anmeldung per Single Sign-on war nicht möglich“ (Google:
„Dieses Google-Konto kann hier nicht verwendet werden…“); das Log nennt die Regel.

## Gruppen Helix-Rollen zuordnen

- **Jede Single-Sign-on-Person erhält** eine Rolle (Standard **Authenticated**), dazu die Rollen ihrer
  Gruppen.
- **Ein Gruppenname** wird so verglichen, wie der Anbieter ihn sendet. Einfache Namen passen auf den letzten
  Teil eines Pfads (`helix-admins` passt auf `/corp/helix-admins`); ein Name, der mit `/` beginnt, passt nur
  auf genau diesen Pfad. Schreiben Sie Leerzeichen in der Datei als `\ `:
  `sso.role-map.data\ team=Report Author`.
- **Rollen werden bei jeder Anmeldung aktualisiert** und gelten auch für die Zeitpläne und Zugriffstoken der
  Person. Eine Gruppenänderung beim Anbieter wirkt ab ihrer nächsten Anmeldung.
- **Die Rollen von SSO-Benutzern lassen sich nicht unter Verwaltung > Benutzer ändern.** Ändern Sie ihre
  Gruppen oder die Rollenzuordnung.
- **Zugeordnete Rollen haben genau die Berechtigungen, die sie unter Verwaltung > Berechtigungen haben.**
  Prüfen Sie die Standardwerte: *Business Analyst* kann nicht planen, und weder *Business Analyst* noch
  *Report Author* dürfen **Inhalte erstellen**, sodass ein geplanter Bericht seine Ausgabe nicht speichern
  kann. Ordnen Sie Gruppen Rollen mit den Berechtigungen zu, die die Personen brauchen.
- Sonderfälle bei Entra: Objekt-IDs, App-Rollen, Graph-Gruppen, eigene Zuordnungen von Mandanten und
  `admin-tenants` ([oben](#microsoft-entra-id-azure-ad)). Google: `user-roles` je Person ([oben](#google)).

## Erste Anmeldung, Benutzerdatensätze und bestehende Konten

**Erste Anmeldung.** Helix legt das Konto selbst an: Es gibt keine Einladung und keinen
Genehmigungsschritt. Es erfasst die Person (Name, Anbieter, die ID des Anbieters für sie, E-Mail, letzte
Anmeldung, Rollen) unter `/etc/helix-sso` im Repository, damit Zeitpläne, Freigaben und Benutzerauswahlen sie
kennen, während sie abgemeldet ist (`sso.user-store=repository`, der Standard). Verwenden Sie `none` nur,
wenn Ihr eigenes Benutzerverzeichnis (zum Beispiel LDAP) bereits jeden SSO-Benutzer und seine Rollen kennt.

**Jeder Name gehört zu einem Anbieterkonto.** Die erste Anmeldung **bindet** den Helix-Benutzernamen an
dieses Anbieterkonto (bei Entra: Mandant und Objekt-ID). Kommt später jemand anderes mit demselben Namen,
wird er abgelehnt.

**SSO-Benutzer verwalten.** **Verwaltung > Benutzer** listet sie unter **Single-Sign-on-Benutzer** auf, mit
„Meldet sich über &lt;Anbieter&gt; an“, **E-Mail**, **Zuletzt angemeldet**, ihren aktuellen Rollen, ihren
**Zugriffstoken** und bei Entra mit Mandanten- und Objekt-ID.

![Ein SSO-Benutzer unter Verwaltung > Benutzer](images/admin-sso-user.png)

**Entfernen** vergisst die Person: Sie verschwindet aus den Benutzerlisten; ihre Zeitpläne laufen ohne
Rollen, bis sie sich wieder anmeldet (übergeben Sie die Zeitpläne vorher: **Zeitpläne >** auswählen **>
Besitzer ändern…**); ihre Zugriffstoken werden widerrufen; und der Name wird freigegeben, sodass die nächste
Person, die sich damit anmeldet, ihn übernimmt. Ihre Dateien bleiben. Um jemanden auszuschließen, entfernen
oder deaktivieren Sie die Person auch beim Identitätsanbieter.

### Bestehende lokale Konten

Hat eine Person bereits ein lokales Helix-Konto (oder ein LDAP- oder Datenbankkonto) mit demselben Namen,
wird die SSO-Anmeldung standardmäßig **abgelehnt**, damit niemand beim Identitätsanbieter dieses Konto
übernehmen kann. Um bestehende Benutzer auf SSO umzustellen und ihre Dateien zu behalten:

1. Sorgen Sie dafür, dass der Benutzername beim Anbieter **derselbe** ist wie ihr Helix-Name (oder wählen
   Sie einen anderen Claim).
2. Verknüpfen Sie die Konten in der Datei: `sso.link.<id>=suzy,pat`, oder während der Umstellung
   `sso.link.<id>=*` (wird bei jedem Start als Warnung protokolliert).
3. Jedes verknüpfte Konto wird bei seiner ersten SSO-Anmeldung gebunden. Wenn sich alle einmal angemeldet
   haben, entfernen Sie das `*`.

Einzelheiten: [Eine bestehende Installation auf SSO umstellen](admin-guide.de.md#eine-bestehende-installation-auf-sso-umstellen).

## Abmeldung und Sitzungsdauer

- **Abmelden** beendet die Helix-Sitzung und bei Anbietern, die das anbieten (Keycloak, Okta, Entra, Auth0
  und die meisten anderen), auch die Sitzung beim Identitätsanbieter und kehrt dann zu
  `https://<server>/pentaho/index.jsp` zurück. Deshalb muss diese Adresse als Weiterleitungs-URI nach der
  Abmeldung registriert sein. Google und Cognito bieten das nicht an: Dort bleiben Personen angemeldet.
- **Sitzungsdauer:** Eine Helix-Sitzung endet nach **120 Minuten ohne Aktivität**. Das ist
  `<session-timeout>` in `tomcat/webapps/pentaho/WEB-INF/web.xml`, in Minuten; starten Sie nach einer
  Änderung neu. Die eigene Sitzung des Identitätsanbieters hat ihre eigene Dauer: Wenn Helix erneut fragt
  und die Person dort noch angemeldet ist, kommt sie direkt zurück.
- Helix hält keine Refresh-Token: Eine Sitzung endet, wenn sie endet, und die Person meldet sich erneut an
  (meist ohne etwas einzugeben).
- **Wo Personen landen:** Nach der Anmeldung kommen sie auf die Seite, die sie öffnen wollten, oder zu
  `sso.post-login-url` (Standard `/console/home`). Starten Sie nach einer Änderung neu.

## Zugriffstoken: Einstellungen für Administratoren

Personen erstellen [Zugriffstoken](#zugriffstoken-für-desktop--und-befehlszeilenwerkzeuge) selbst. In
`sso.properties` (nach einer Änderung neu starten):

| Einstellung | Standard | Was sie bewirkt |
| --- | --- | --- |
| `sso.tokens.enabled` | `true` | Erlaubt Personen, Zugriffstoken zu erstellen. |
| `sso.tokens.default-days` | `90` | Die zuerst angebotene Laufzeit. |
| `sso.tokens.max-days` | `365` | Die längste erlaubte Laufzeit (1 bis 3650). |
| `sso.tokens.max-per-user` | `10` | Wie viele Token eine Person haben darf. |

- Administratoren können die Token jeder Person auf deren Karte unter **Verwaltung > Benutzer** sehen und
  widerrufen. Wird die Person entfernt, werden alle widerrufen.
- Token verwenden die **aktuellen** Rollen der Person: Eine Gruppenänderung oder das Entfernen wirkt sofort.
- Helix speichert nur einen versiegelten Hash jedes Tokens, nie das Token selbst. Wie Token und
  SSO-Benutzerdatensätze gespeichert werden, beschreibt
  [System folders under /etc and sealed Helix SSO records](https://ramaizmansoor.atlassian.net/wiki/spaces/HELIX/pages/3441102).
- Dienste, die bereits Zugangsdaten bei Ihrem Identitätsanbieter haben, können die API stattdessen mit den
  eigenen Zugriffstoken des Anbieters aufrufen: **API-Zielgruppe (Audience)** im Bereich, und
  [Dienste, die die API mit Token des Identitätsanbieters aufrufen](admin-guide.de.md#dienste-die-die-api-mit-token-des-identitätsanbieters-aufrufen).

## Alle Einstellungen in sso.properties

Die Datei ist `pentaho-solutions/system/helix-sso/sso.properties`. **Starten Sie den Server neu, nachdem
Sie sie von Hand bearbeitet haben.** Ein Fehler hält das Plugin beim Start an, und `pentaho.log` nennt die
Eigenschaft.

### Je Identitätsanbieter: `sso.registration.<id>.…`

| Einstellung | Feld in der Konsole | Standard | Was sie bewirkt |
| --- | --- | --- | --- |
| `sso.registrations` | (die Liste) | keiner | Die IDs der Anbieter, durch Kommas getrennt. |
| `display-name` | Beschriftung der Schaltfläche | die ID | „Mit *…* anmelden“. |
| `show-on-sign-in` | Bei der Anmeldung anzeigen | `true` | `false` blendet nur die Schaltfläche aus. |
| `provider` | Anbieter | `oidc` | `keycloak`, `okta`, `entra` (`azure`, `azure-ad`, `azuread`, `microsoft`), `google`, `cognito` (`aws`, `aws-cognito`), `auth0`, `oidc`. |
| `issuer-uri` | Aussteller-URL / Aussteller-URL ersetzen | aus der Voreinstellung | Der Aussteller; hat Vorrang vor der Voreinstellung. Pflicht für `oidc`. |
| `base-url`, `realm` | Keycloak-Adresse, Realm | Pflicht für Keycloak | |
| `domain` | Domain | Pflicht für Okta, Auth0 | Ein Hostname, ohne `https://`. |
| `authorization-server` | Autorisierungsserver | keiner | Eigener Okta-Autorisierungsserver, etwa `default`. |
| `tenant` | Verzeichnis-ID (Mandanten-ID) | Pflicht für Entra | Mandanten-ID, bestätigte Domain, `organizations` oder `common`. |
| `authority-host` | Authority-Host | `login.microsoftonline.com` | Nationale Clouds von Entra. |
| `user-pool-id`, `region` | User-Pool-ID, Region | Pflicht für Cognito | Region aus der Pool-ID, sofern nicht gesetzt. |
| `client-id` | Client-ID | Pflicht | |
| `client-secret` | Client-Geheimnis | keines | Das Geheimnis, `env:NAME` oder `ENC:…`. Keines: öffentlicher Client mit PKCE. |
| `client-auth`, `client-key`, `client-key-password`, `client-key-id` | (nur in der Datei) | `client_secret` | Ein privater Schlüssel statt eines Geheimnisses. |
| `scopes` | Bereiche (Scopes) | `openid,profile,email` | Muss `openid` enthalten. |
| `user-name-claim` | Benutzernamen-Claim | der der Voreinstellung, sonst `sso.user-name-claim` | |
| `groups-claim` | Gruppen-Claim | der der Voreinstellung, sonst `sso.groups-claim` | Namen mit Namensraum und mit Punkten funktionieren. |
| `allowed-domains` | Zulässige Domains | alle; Pflicht für Google | |
| `allowed-tenants` | Zulässige Mandanten | alle; Pflicht für Entra mit mehreren Mandanten | |
| `tenant-domains.<tenant id>` | Benutzernamen nach Mandant | keine | Entra, mehrere Mandanten. |
| `allow-unlisted-domains` | Neue Benutzernamen in anderen Domains akzeptieren | `false` | |
| `trust-unverified-email` | E-Mail-Adressen akzeptieren, die der Anbieter nicht bestätigt hat | `false` | |
| `role-map.<group>` | Zeilen unter Rollen für diesen Anbieter | keine | Die eigene Rollenzuordnung dieses Anbieters. |
| `admin-tenants` | (nur in der Datei) | keine | Entra-Mandanten, deren Personen Administratorrollen aus der gemeinsamen Zuordnung erhalten. |
| `tenant-role-map.<tenant id>.<group>` | (nur in der Datei) | keine | Die eigene Zuordnung eines Entra-Mandanten. |
| `graph-groups`, `graph-host` | (nur in der Datei) | `false` | Entra: Gruppen aus Microsoft Graph lesen. |
| `user-roles.<email>` | (nur in der Datei) | keine | Google: Rollen für eine namentlich genannte Person. |
| `bearer-audience` | API-Zielgruppe (Audience) | aus | Zugriffstoken dieses Anbieters an der API akzeptieren. |
| `bearer-issuers` | (nur in der Datei) | keine | Weitere Aussteller solcher Token. |
| `service-account.<client id>` | (nur in der Datei) | keiner | Der Helix-Benutzer, als der das Token eines Dienstes handelt. |

### Für alle Anbieter

| Einstellung | Feld in der Konsole | Standard | Was sie bewirkt |
| --- | --- | --- | --- |
| `sso.user-name-claim` | | `preferred_username` | Der Benutzernamen-Claim, wenn Voreinstellung und Anbieter keinen nennen. **Ändern Sie ihn nicht, nachdem sich Personen angemeldet haben.** |
| `sso.groups-claim` | | `groups` | Der Gruppen-Claim, wenn Voreinstellung und Anbieter keinen nennen. |
| `sso.default-role` | Jede Single-Sign-on-Person erhält | `Authenticated` | |
| `sso.role-map.<group>` | Zeilen unter Rollen für Alle Anbieter | keine | Gilt für jeden Anbieter ohne eigene Zuordnung. |
| `sso.reserved-user-names` | | `admin` | Namen, die SSO nie verwenden darf. Tragen Sie Ihr Notfallkonto ein. |
| `sso.link.<id>` | | keine | Bestehende lokale Konten, als die sich dieser Anbieter anmelden darf; `*` für alle (nur zur Umstellung). |
| `sso.user-store` | | `repository` | `repository` oder `none`. Neustart nötig. |
| `sso.auto-redirect` | Direkt zum Identitätsanbieter weiterleiten | `false` | Nur, wenn genau ein Anbieter angezeigt wird. |
| `sso.post-login-url` | | `/console/home` | Wo Personen landen. Neustart nötig. |
| `sso.tokens.*` | | siehe oben | Zugriffstoken. |

## Alle Meldungen und was zu tun ist

### Auf der Anmeldeseite

| Meldung | Ursache | Lösung |
| --- | --- | --- |
| Die Anmeldung über &lt;Anbieter&gt; ist gerade nicht verfügbar. … | Das Discovery-Dokument des Anbieters hat nicht innerhalb von 2 Sekunden geantwortet: Der Anbieter ist ausgefallen, vom Server aus nicht erreichbar, oder der Aussteller ist falsch. | **Verbindung testen**; prüfen Sie vom Server aus Adresse, DNS, Firewall und Proxy. |
| Single Sign-on ist gerade nicht verfügbar. … | Der Anbieter im Link ist nicht mehr konfiguriert. | Verwenden Sie die Schaltflächen auf der Seite. |
| Die Anmeldung per Single Sign-on war nicht möglich. Wenn das wiederholt passiert, wenden Sie sich an Ihren Administrator. | Helix hat die Anmeldung abgelehnt. Die Log-Zeile `SSO sign-in through '<id>' refused: <reason>` nennt den Grund (Tabelle unten). Nichts im Log: meist ein falsches Client-Geheimnis oder eine Zeitabweichung. | Siehe unten. |
| Dieses Google-Konto kann hier nicht verwendet werden. … | Privates Google-Konto oder ein Workspace, der nicht in **Zulässige Domains** steht. | Firmenkonto verwenden; die Domain hinzufügen, wenn es Ihre ist. |
| Benutzername und Passwort stimmen nicht überein. … | Nur beim Passwortformular. | |
| Zu viele fehlgeschlagene Anmeldungen. … | 10 fehlgeschlagene Passwortanmeldungen von einer Adresse innerhalb von 24 Stunden. | Warten oder den Server neu starten. |
| Sie haben sich abgemeldet. | Normale Abmeldung. | |

### Gründe in `pentaho.log` (`SSO sign-in through '<id>' refused: …`)

| Grund im Log | Lösung |
| --- | --- |
| `The identity provider sent no '<claim>' claim` | Setzen Sie **Benutzernamen-Claim**, oder fügen Sie den Claim beim Anbieter hinzu (Scope `profile`). |
| `'<name>' is reserved for a local account` | Ein reservierter Name (`sso.reserved-user-names`). Verwenden Sie ein anderes Konto. |
| `'<name>' cannot be used as a user name` | Der Name enthält Zeichen, die Helix nicht verwenden kann. Wählen Sie einen anderen Claim. |
| `'<name>' is an existing local account not linked to '<id>'` | Verknüpfen Sie es mit `sso.link.<id>`, oder benennen Sie um. |
| `'<name>' belongs to another account at the identity provider` | Der Name ist an jemand anderen gebunden (oder an einen neu angelegten Realm). Entfernen Sie den alten SSO-Benutzer, wenn das richtig ist. |
| `'<name>' belongs to SSO users of '<other id>'` | Der Name wurde zuerst über einen anderen Anbieter verwendet. |
| `the identity provider has not verified the email address` | Bestätigen Sie sie beim Anbieter, oder (mit Bedacht) **E-Mail-Adressen akzeptieren, die der Anbieter nicht bestätigt hat**. |
| `the user's domain (…) is not in …allowed-domains` | Fügen Sie die Domain hinzu, oder die Person gehört nicht zu Ihnen. |
| `the user's directory (tenant …) is not in …allowed-tenants` | Fügen Sie den Mandanten hinzu, wenn er zugelassen sein soll. |
| `is a personal Google account` / `has an account of the Google Workspace '…'` | Google: Verwenden Sie ein Firmenkonto; fügen Sie die Domain des Workspace hinzu, wenn es Ihrer ist. |
| `… nothing gives it to tenant …` | Entra, mehrere Mandanten: Setzen Sie **Benutzernamen nach Mandant**. |
| `the ID token has no tid or oid` | Entra: Behalten Sie `profile` in den **Bereiche (Scopes)**. |
| `'<id>' is no longer a configured identity provider` | Der Anbieter wurde entfernt, während sich die Person anmeldete. |
| `could not read the SSO users …` | Das Repository konnte nicht gelesen werden; suchen Sie die Ursache im Server-Log. |

### Beim Speichern der Seite Single Sign-on

| Meldung | Lösung |
| --- | --- |
| Geben Sie eine ID ein: Buchstaben, Ziffern, „-“ und „_“. | |
| Ein anderer Identitätsanbieter hat bereits diese ID. | Wählen Sie eine andere ID. |
| Geben Sie die Aussteller-URL ein (http oder https). / Geben Sie eine http- oder https-URL ein. | |
| Geben Sie die Client-ID ein. | |
| Die Bereiche müssen openid enthalten. | |
| Geben Sie den Namen der Umgebungsvariablen ein: Buchstaben, Ziffern und „_“, nicht mit einer Ziffer beginnend. | |
| Geben Sie das Client-Geheimnis ein oder wählen Sie eine andere Option. | |
| &lt;Feld&gt;: für diesen Anbieter erforderlich. | Füllen Sie das eigene Feld des Anbieters aus (Mandant, Domain, Pool-ID …). |
| &lt;Feld&gt;: ein Hostname, ohne https:// und ohne Pfad. | Für **Domain** bei Okta/Auth0 und **Authority-Host** bei Entra. |
| &lt;Feld&gt;: nur Buchstaben, Ziffern, „.“, „_“ und „-“. | Für Mandant, Realm, Autorisierungsserver, Region. |
| &lt;Feld&gt;: etwa eu-west-1_AbCdEf123. | **User-Pool-ID** bei Cognito. |
| Google braucht mindestens eine zulässige Domain, oder * für jedes Google-Konto. | |
| Mit organizations oder common: Listen Sie die zulässigen Mandanten auf, oder * für jede Organisation. | |
| Geben Sie zu jedem Mandanten die Verzeichnis-ID (Mandanten-ID) und mindestens eine Domain an, oder entfernen Sie die Zeile. / Ein Mandant ist doppelt aufgeführt. | |
| Geben Sie in jeder Rollenzuordnung einen Gruppennamen ein oder entfernen Sie die leere Zeile. / Eine Gruppe ist doppelt zugeordnet. / Wählen Sie für jede Gruppe mindestens eine Rolle. | |
| Die direkte Weiterleitung zum Identitätsanbieter erfordert genau einen bei der Anmeldung angezeigten Anbieter. | |
| Nicht gespeichert: &lt;Problem&gt; | Die Prüfung des Servers ist fehlgeschlagen; das Problem nennt die Einstellung. |
| Jemand hat die Single-Sign-on-Einstellungen geändert, seit diese Seite geladen wurde. … | Laden Sie neu und nehmen Sie Ihre Änderungen erneut vor. |
| Zum Ändern von Single Sign-on benötigen Sie die Berechtigung „Sicherheit verwalten“. | Wenden Sie sich an einen Administrator. |

### Beim Serverstart (`pentaho.log`)

Ein Fehler in `sso.properties` hält SSO beim Start mit einer dieser Meldungen an (das Passwortformular
funktioniert weiter):

- `sso.registration.<id>.<field> is required for this provider (…), or set sso.registration.<id>.issuer-uri`
- `… must be a host name, without https:// or a path` / `… may only use letters, digits, '.', '_' and '-'`
- `… user-pool-id must look like <region>_<id>, e.g. eu-west-1_AbCdEf123`
- `… provider must be one of oidc, entra, google, okta, auth0, cognito or keycloak`
- `… issuer-uri is required` / `… is not a URL` / `… must be an http(s) URL with a host`
- `… scopes must include 'openid'`
- `… allowed-domains is required for Google sign-in`
- `… allowed-tenants is required with a multi-tenant Microsoft Entra issuer`
- `… names environment variable NAME, which is not set`: Setzen Sie sie für den Serverprozess und starten
  Sie neu.
- `… is encrypted (ENC:) but cannot be decrypted`: Geben Sie das Geheimnis in der Konsole erneut ein.
- `registration id '…' may only use letters, digits, '_' and '-'` / `… is listed twice`
- `sso.auto-redirect=true needs exactly one identity provider shown on the sign-in page`
- `sso.user-store must be 'repository' or 'none'` / `sso.post-login-url must be a path in the server, starting with one '/'`
- `… user-roles works only for Google` / `… needs sso.user-store=repository` / `… must end in an email address`
- `… must be a whole number` / `… must be between <min> and <max>` (Token-Einstellungen)

Wenn alles funktioniert, gibt es eine Zeile je Anbieter: `SSO sign-in method published: AuthenticationMethod{id='<id>', …}`.

## Checkliste für Administratoren

1. ☐ Das SSO-Plugin ist installiert, und **Verwaltung > Single Sign-on** ist vorhanden.
2. ☐ Ein lokaler Administrator kann sich unter `https://<server>/pentaho/Login?local=1` anmelden, und sein
   Name steht in `sso.reserved-user-names`.
3. ☐ `fully-qualified-server-url` in `pentaho-solutions/system/server.properties` ist die Adresse, die
   Personen verwenden.
4. ☐ Beim Anbieter: eine Webanwendung mit der **Weiterleitungs-URI** und der **Weiterleitungs-URI nach der
   Abmeldung** für Ihren Server und Ihre ID, den Scopes `openid profile email` und einem **Gruppen-Claim** im
   ID-Token.
5. ☐ Das Client-Geheimnis (oder der Schlüssel) liegt auf dem Server, am besten als Umgebungsvariable, die vor
   dem Start gesetzt wird.
6. ☐ Die richtigen Personen (oder Gruppen) sind der Anwendung beim Anbieter zugewiesen.
7. ☐ Der Anbieter ist in Helix hinzugefügt; **Verbindung testen** besteht alle vier Prüfungen.
8. ☐ Gruppen sind Rollen zugeordnet, je Anbieter, wenn es mehr als einen gibt; die Rollen haben die
   Berechtigungen, die Personen brauchen (Planen, **Inhalte erstellen**).
9. ☐ Google: **Zulässige Domains** gesetzt. Entra mit mehreren Mandanten: **Zulässige Mandanten**,
   **Benutzernamen nach Mandant** und `admin-tenants`.
10. ☐ Bestehende lokale Benutzer, die auf SSO umstellen: Die Namen stimmen überein, und `sso.link` ist
    während der Umstellung gesetzt.
11. ☐ In einem privaten Fenster getestet: als normale Person und als Administrator anmelden, Rollen prüfen,
    abmelden, wieder anmelden.
12. ☐ Ein Zugriffstoken in einem Desktop-Werkzeug getestet.
13. ☐ Notiert, wann das Client-Geheimnis oder Zertifikat abläuft und wer es erneuert.

## Fehlerbehebung und FAQ

**Niemand kann sich anmelden, und ich bin aus Helix ausgesperrt.** Verwenden Sie
`https://<server>/pentaho/Login?local=1` mit dem lokalen Administrator. Ist die Einstellungsdatei
fehlerhaft, korrigieren Sie `sso.properties` (der Fehler steht in `pentaho.log`) und starten Sie neu.

**Die Anmeldeschaltfläche erscheint nicht.** Kein Anbieter ist gespeichert, **Bei der Anmeldung anzeigen**
des Anbieters ist aus, oder das Plugin ist nicht gestartet (suchen Sie `SSO sign-in method published` in
`pentaho.log`).

**Personen erhalten „gerade nicht verfügbar“.** Der Helix-*Server* erreicht den Anbieter nicht. Verwenden Sie
**Verbindung testen**: Der Test läuft auf dem Server, nicht in Ihrem Browser. Prüfen Sie Proxys und Firewalls
auf dem Server.

**Alle werden direkt nach dem Anbieter abgelehnt, und im Log steht nichts.** Fast immer das
Client-Geheimnis (falsch, abgelaufen, neu erzeugt oder mit einem Zeilenumbruch). Geben Sie es erneut ein.
Prüfen Sie auch, ob die Uhr des Servers stimmt (NTP): Mehr als eine Minute Abweichung lässt Token abgelaufen
erscheinen.

**Der Anbieter zeigt einen Fehler zur Weiterleitungs-URI.** Vergleichen Sie die `redirect_uri` in der
Adressleiste des Browsers mit den beim Anbieter registrierten. Erreichen Personen Helix unter mehr als einer
Adresse oder einem Port, registrieren Sie jede.

**Personen melden sich an, haben aber nur die Standardrolle.** Prüfen Sie den Gruppen-Claim beim Anbieter
(im ID-Token), den Claim-Namen in Helix (**Gruppen-Claim**) und die genauen Gruppennamen unter **Rollen**
(Entra: Objekt-IDs).

**Die Rollen einer Person haben sich nicht geändert, nachdem ich ihre Gruppen geändert habe.** Sie ändern sich
bei der nächsten Anmeldung. Bitten Sie die Person, sich ab- und wieder anzumelden.

**Kann ich einem SSO-Benutzer unter Verwaltung > Benutzer eine Rolle geben?** Nein. Verwenden Sie seine
Gruppen (oder bei Google `user-roles`).

**Können Personen sowohl ein Passwort als auch SSO verwenden?** Nur bei lokalen Konten, die ihr Passwort
behalten. SSO-Benutzer haben kein Helix-Passwort; Desktop-Werkzeuge verwenden Zugriffstoken.

**Laufen geplante Berichte weiter, wenn die Person abgemeldet ist?** Ja, mit ihren Rollen aus der letzten
Anmeldung (mit `sso.user-store=repository`).

**Was ist, wenn jemand ausscheidet?** Deaktivieren Sie die Person beim Anbieter: Sie kann sich nicht mehr
anmelden. Entfernen Sie dann ihren SSO-Benutzer unter **Verwaltung > Benutzer**, was auch ihre Zugriffstoken
widerruft; übergeben Sie vorher ihre Zeitpläne.

**Kann ich den Benutzernamen-Claim später ändern?** Nicht gefahrlos: Basisordner, Besitzer, Zeitpläne und
Berechtigungen verwenden den Namen. Entscheiden Sie das, bevor sich Personen anmelden.

**Kann ich die ID eines Anbieters umbenennen?** Nein: Sie ist Teil der Weiterleitungs-URI, und die
Benutzernamen der Personen sind an den Anbieter gebunden, den sie zuerst verwendet haben. Um auf eine neue ID
umzusteigen, fügen Sie den neuen Anbieter hinzu, entfernen den alten und entfernen die betroffenen
SSO-Benutzer unter **Verwaltung > Benutzer** (ihre Dateien bleiben): Bei ihrer nächsten Anmeldung über den
neuen Anbieter werden dieselben Namen erneut gebunden, und sie finden ihre Dateien wieder. Tun Sie das für
alle gleichzeitig, damit niemand sonst einen freigegebenen Namen übernehmen kann.

**Wo sind die Logs?** `tomcat/logs/pentaho.log`, Logger `org.pentaho.platform.security.sso`.
