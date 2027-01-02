# Helix Single Sign-on: Administratorhandbuch

*[English](admin-guide.md)*

Mit dem Helix-SSO-Plugin melden sich Personen über den Identitätsanbieter (IdP) Ihrer Organisation per
OpenID Connect bei Helix an: Keycloak, Microsoft Entra ID, Okta, Auth0, Google und andere. Außerdem
erhalten Desktop- und Befehlszeilenwerkzeuge einen Zugang (persönliche Zugriffstoken), und Dienste
können die REST-API mit den Token des Identitätsanbieters aufrufen.

Sonst ändert sich an Helix nichts. Lokale Konten funktionieren weiter, und ein lokaler Administrator
kann sich jederzeit mit Passwort anmelden (das „Notfallkonto“), wenn der Identitätsanbieter ausgefallen
oder falsch konfiguriert ist.

SSO-Benutzer verwalten (Verwaltung > Benutzer), die SSO-Einstellungen (Verwaltung > Single Sign-on) und
Zugriffstoken erstellen (Benutzermenü > Zugriffstoken) sind Seiten der Helix-Konsole unter
`/pentaho/console/`, die zum Server gehört. Administratoren können für Skripte auch
[REST-Aufrufe](#sso-benutzer-mit-rest-aufrufen-verwalten) verwenden.

- [Was sich für Benutzer ändert](#was-sich-für-benutzer-ändert)
- [Plugin installieren](#plugin-installieren)
- [Helix beim Identitätsanbieter registrieren](#helix-beim-identitätsanbieter-registrieren)
- [In der Konsole konfigurieren](#in-der-konsole-konfigurieren)
- [Das Plugin konfigurieren: alle Einstellungen](#das-plugin-konfigurieren-alle-einstellungen)
- [Rollen und Berechtigungen](#rollen-und-berechtigungen)
- [Eine bestehende Installation auf SSO umstellen](#eine-bestehende-installation-auf-sso-umstellen)
- [SSO-Benutzer verwalten](#sso-benutzer-verwalten)
- [Zugriffstoken](#zugriffstoken)
- [Dienste, die die API mit Token des Identitätsanbieters aufrufen](#dienste-die-die-api-mit-token-des-identitätsanbieters-aufrufen)
- [Fehlerbehebung](#fehlerbehebung)
- [Sicherheitshinweise](#sicherheitshinweise)

## Was sich für Benutzer ändert

- Die Anmeldeseite zeigt **Mit &lt;Anbieter&gt; anmelden** über einem eingeklappten Passwortformular.
  Personen melden sich beim Identitätsanbieter an und kommen angemeldet zu Helix zurück, mit Rollen aus
  ihren Gruppen beim Identitätsanbieter.
- Wer sich von Helix abmeldet, wird auch vom Identitätsanbieter abgemeldet.
- Basisordner, Zeitpläne und Freigaben funktionieren wie für jeden Helix-Benutzer. Geplante Berichte
  laufen auch, während die Person abgemeldet ist.
- Für Spoon, Kitchen, Pan, Report Designer und die Import- und Exportwerkzeuge erstellen Personen in
  der Konsole ein Zugriffstoken (Benutzermenü > **Zugriffstoken**) und verwenden es als Passwort. Siehe
  das [Benutzerhandbuch](user-guide.de.md).

## Plugin installieren

Das Plugin ist nicht Teil des ZIP-Archivs des Helix-CE-Servers.

1. Besorgen Sie `helix-sso-plugin-<version>.zip`:
   - **Aus der CI (am einfachsten):** Jeder Lauf des Workflows *Helix SSO* auf `helix-rebrand` hängt es
     als Artefakt `helix-sso-plugin` an. Laden Sie es von der Seite des Laufs herunter oder mit
     `gh run download <run id> -R rmansoor/pentaho-platform -n helix-sso-plugin`. GitHub bewahrt
     Artefakte 90 Tage lang auf.
   - **Selbst bauen:** `mvn -o package -pl extensions,helix-sso-plugin -DskipTests` in einem Checkout
     desselben Branches wie Ihr Server. Dafür müssen alle Pentaho-Abhängigkeiten bereits in Ihrem
     lokalen Maven-Repository liegen (`-o`); ein Online-Build braucht außerdem Zugriff auf die
     Pentaho-Paket-Registry (`PACKAGES_READ_TOKEN`, siehe `.github/ci-maven-settings.sh`).
2. Stoppen Sie den Server und entpacken Sie das Archiv nach `pentaho-solutions/system/`. Dabei
   entsteht `system/helix-sso/`.
3. Fügen Sie einen Identitätsanbieter hinzu: in der Konsole (Verwaltung > Single Sign-on), sobald
   der Server läuft, oder in `system/helix-sso/sso.properties` (siehe unten). Im Auslieferungszustand
   richtet die Datei keinen Identitätsanbieter ein und ordnet keiner Gruppe eine Rolle zu: Single
   Sign-on bleibt aus, und die Anmeldeseite zeigt nur das Passwortformular, bis Sie einen hinzufügen.
4. Starten Sie den Server und suchen Sie in `tomcat/logs/pentaho.log` eine Zeile je Identitätsanbieter:

   ```
   INFO  [...SsoAuthenticationMethods] SSO sign-in method published: AuthenticationMethod{id='keycloak', ...}
   ```

   Öffnen Sie dann `https://<server>/pentaho/Login`: Dort sollte **Mit &lt;Anzeigename&gt; anmelden**
   stehen. Ein Fehler in `sso.properties` hält das Plugin beim Start an, mit einer Meldung, die die
   Einstellung nennt (und ohne „published“-Zeile).

**Von Hand aktualisieren:** Das Archiv enthält die ausgelieferte `sso.properties`, ohne Ihre Anbieter.
Sichern Sie `system/helix-sso/sso.properties`, bevor Sie eine neue Version entpacken, und legen Sie
die Datei vor dem Start des Servers wieder zurück. Der Plugin-Manager erledigt das selbst, wenn er
das Plugin aktualisiert.

Um SSO zu entfernen, stoppen Sie den Server und löschen `system/helix-sso/`. Die erfassten Benutzer
bleiben im Repository unter `/etc/helix-sso`, bis Sie sie entfernen (siehe
[SSO-Benutzer verwalten](#sso-benutzer-verwalten)).

## Helix beim Identitätsanbieter registrieren

Jeder Identitätsanbieter braucht dieselben vier Angaben. `<server>` ist die Adresse, unter der Helix
erreichbar ist, etwa `https://bi.example.com`, und `<id>` ist der Name, den Sie dem Anbieter in
`sso.registrations` geben.

| Was | Wert |
| --- | --- |
| Anwendungstyp | Webanwendung, vertraulich (confidential), Authorization-Code-Flow |
| Weiterleitungs-URI | `https://<server>/pentaho/login/oauth2/code/<id>` |
| Weiterleitungs-URI nach der Abmeldung | `https://<server>/pentaho/index.jsp` |
| Scopes | `openid profile email` |

Außerdem braucht das ID-Token einen **Gruppen-Claim**, damit Rollen zugeordnet werden können.

Helix bildet beide Adressen aus der Adresse im Browser. Wenn Helix unter mehreren Hostnamen oder Ports
erreichbar ist, registrieren Sie jede davon. Setzen Sie außerdem `fully-qualified-server-url` in
`system/server.properties` auf die Hauptadresse.

### Keycloak

1. In Ihrem Realm: **Clients > Create client**. Wählen Sie OpenID Connect, Client-ID `helix-server`,
   und schalten Sie **Client authentication** ein.
2. **Valid redirect URIs:** `https://<server>/pentaho/*`. **Valid post logout redirect URIs:**
   `https://<server>/pentaho/*`.
3. Reiter **Credentials**: Kopieren Sie das Client-Geheimnis.
4. **Client scopes > helix-server-dedicated > Add mapper > By configuration > Group Membership**.
   Verwenden Sie den Token-Claim-Namen `groups`, schalten Sie **Full group path** aus und fügen Sie ihn
   dem ID-Token hinzu.
5. In `sso.properties` entweder `provider=keycloak` mit `base-url=https://<keycloak>` und
   `realm=<realm>`, oder die Aussteller-URI `issuer-uri=https://<keycloak>/realms/<realm>`.
6. Empfohlen: **Advanced > Advanced settings > Proof Key for Code Exchange Code Challenge Method**: `S256`.
   Helix sendet bei jeder Anmeldung eine PKCE-Challenge, sodass Keycloak dann eine Anmeldung ohne sie ablehnen kann.

Verwenden Sie für Keycloak eine Adresse, die sowohl in den Browsern der Benutzer als auch auf dem
Helix-Server funktioniert. Keycloak benennt seinen Aussteller nach der Adresse, unter der es aufgerufen
wird, und Helix lehnt Token jedes anderen Ausstellers ab. Läuft Keycloak in einem Container, ist
`localhost` im Container nicht das `localhost` des Helix-Servers.

### Microsoft Entra ID (Azure AD)

1. **App registrations > New registration**. Wählen Sie die Plattform **Web** und geben Sie die
   Weiterleitungs-URI von oben ein. Fügen Sie unter **Authentication** die URI für nach der Abmeldung als
   zweite Weiterleitungs-URI hinzu: Entra prüft die Adresse, zu der es nach der Abmeldung zurückkehrt,
   gegen diese Liste.
   - *Accounts in this organizational directory only* für Ihre eigenen Mitarbeitenden (ein Mandant).
   - *Accounts in any organizational directory* nur, wenn sich Personen aus anderen Organisationen
     anmelden müssen (mehrere Mandanten; siehe unten).
2. **Certificates & secrets**: Erstellen Sie ein Client-Geheimnis.
3. **Token configuration > Add groups claim**: Wählen Sie *Security groups* (oder *Groups assigned to
   the application*), ausgegeben im ID-Token. Entra sendet die **Objekt-IDs** der Gruppen, nicht ihre
   Namen; ordnen Sie diese IDs in der eigenen Rollenzuordnung von Entra zu
   (`sso.registration.entra.role-map.6f1d...=Administrator`). Alternativ
   definieren Sie **App-Rollen** an der Registrierung, weisen sie Gruppen zu und setzen
   `groups-claim=roles`: Dann verwendet die Rollenzuordnung die Werte der App-Rollen, die besser lesbar
   sind als IDs.
4. In `sso.properties`:

   ```properties
   sso.registration.entra.provider=entra
   sso.registration.entra.tenant=<directory (tenant) id>
   sso.registration.entra.client-id=<application (client) id>
   sso.registration.entra.client-secret=env:HELIX_SSO_ENTRA_SECRET
   ```

   Das entspricht `issuer-uri=https://login.microsoftonline.com/<tenant id>/v2.0`. Für eine nationale
   Cloud ergänzen Sie `authority-host=login.microsoftonline.us` (US Government) oder
   `login.partner.microsoftonline.cn` (China).
5. `preferred_username` ist der UPN der Person (`alice@example.com`). Er wird zum Helix-Benutzernamen;
   lesen Sie daher [Eine bestehende Installation auf SSO umstellen](#eine-bestehende-installation-auf-sso-umstellen),
   wenn sich Ihre Benutzer bisher mit Kurznamen anmelden. Verwenden Sie bei Entra nicht `email` als
   Benutzernamen: Entra bestätigt die Adresse nicht, deshalb lehnt Helix sie ab, sofern Sie nicht
   `trust-unverified-email=true` setzen.
6. **Viele Gruppen:** Wer in mehr als 200 Gruppen ist, erhält gar keinen Gruppen-Claim („Overage“ bei
   Entra). Helix vergibt dann nur die Standardrolle und protokolliert das. Wählen Sie in Schritt 3
   *Groups assigned to the application* oder verwenden Sie App-Rollen, damit die Liste kurz bleibt. Geht
   beides nicht, kann Helix [Microsoft Graph fragen](#gruppen-aus-microsoft-graph-lesen).

**Mehrere Mandanten** (`tenant=organizations`, oder `common`, um auch private Microsoft-Konten
einzuschließen): Die Entra-Benutzer jeder Organisation könnten Ihre Anmeldung erreichen, daher müssen
Sie angeben, welche Verzeichnisse sich anmelden dürfen. Helix prüft den Aussteller jedes ID-Tokens gegen
den eigenen Mandanten der Person und lehnt alle anderen ab:

```properties
sso.registration.entra.tenant=organizations
sso.registration.entra.allowed-tenants=<tenant id>,<partner tenant id>
```

`allowed-tenants=*` lässt jede Organisation zu; verwenden Sie das nur mit gut durchdachtem `sso.link`
und gut durchdachter Rollenzuordnung. Siehe [Rollen aus mehreren Mandanten](#rollen-aus-mehreren-mandanten).

**Legen Sie fest, welche Benutzernamen zu welchem Mandanten gehören.** Jede Organisation wählt den
`preferred_username` ihrer Benutzer selbst, daher kann ein fremder Mandant einen Namen senden, der zu
einem Ihrer Benutzer passt. Listen Sie bei mehr als einem zugelassenen Mandanten oder bei `*` die Domains
jedes Mandanten auf:

```properties
sso.registration.entra.tenant-domains.<tenant id>=example.com,example.de
sso.registration.entra.tenant-domains.<partner tenant id>=partner.example
```

- Ein Name in einer aufgelisteten Domain kann nur von diesem Mandanten aus erstmals verwendet werden.
- **Ein neuer Name in einer anderen Domain wird abgelehnt**, ebenso ein neuer Name ohne Domain. Sollen
  solche Namen dem zugelassenen Mandanten gehören, der sie zuerst sendet, setzen Sie
  `allow-unlisted-domains=true`. Ein bestehendes lokales Konto wird dadurch nie geöffnet: Dafür muss der
  Mandant aufgelistet sein, auch mit `sso.link`.
- Steht in `allowed-tenants` genau eine Mandanten-ID, brauchen Sie `tenant-domains` nicht.
- Für Personen, die sich schon einmal angemeldet haben, gelten diese Regeln nicht, solange sich Helix die
  SSO-Benutzer merkt (`sso.user-store=repository`, der Standard).

Für [Bearer-Token](#was-sie-je-anbieter-setzen) von Personen und Diensten dieser Mandanten gelten dieselben
Regeln.

#### Gruppen aus Microsoft Graph lesen

Bei Personen in mehr als 200 Gruppen kann Helix die Gruppen während der Anmeldung aus Microsoft Graph
lesen. Das ist standardmäßig ausgeschaltet:

```properties
sso.registration.entra.graph-groups=true
```

- **Erteilen Sie zuerst die Berechtigung.** Helix fordert dann zusätzlich die delegierte
  Microsoft-Graph-Berechtigung `User.Read` (*Sign in and read user profile*) an. Prüfen Sie an der
  App-Registrierung unter **API permissions**, ob sie aufgeführt ist, und wählen Sie **Grant admin
  consent**. Sonst werden eventuell alle bei der nächsten Anmeldung um Zustimmung gebeten, oder sie können
  sich nicht anmelden, wenn Personen in Ihrer Organisation nicht selbst zustimmen dürfen. Bei mehreren
  Mandanten macht das der Administrator jedes Mandanten.
- Graph liefert die **Objekt-IDs** der Gruppen. Die Rollenzuordnung muss daher diese verwenden, auch wenn
  Ihre ID-Token Gruppennamen enthalten. Graph liefert alle Gruppen der Person, auch über andere Gruppen
  und einschließlich Microsoft-365-Gruppen und Verteilerlisten.
- Helix fragt nur, wenn Entra meldet, dass es die Gruppen weggelassen hat, und nur mit
  `groups-claim=groups` (dem Standard). Andere Anmeldungen werden nicht langsamer.
- **Antwortet Graph nicht richtig, erhält die Person nur die Standardrolle**, und das Protokoll nennt den
  Grund. Das geschieht auch nach 10 Sekunden oder bei mehr als 5.000 Mitgliedschaften. Diese Rollen gelten
  bis zur nächsten Anmeldung auch für ihre Zeitpläne und Zugriffstoken.
- Der Server muss Graph über HTTPS erreichen können. Helix leitet die Adresse aus Ihrer Anmeldeadresse ab:
  `graph.microsoft.com`, `graph.microsoft.us` oder `microsoftgraph.chinacloudapi.cn`. Für die DoD-Cloud der
  US-Regierung setzen Sie `sso.registration.entra.graph-host=dod-graph.microsoft.us`.
- Bei Bearer-Token an der API hilft das nicht: Sie sind für Helix ausgestellt und bei Graph nicht gültig.

#### Rollen aus mehreren Mandanten

Gruppen und App-Rollen vergeben die Administratoren jeder Organisation selbst. Bei mehr als einem
zugelassenen Mandanten oder bei `*` achtet Helix daher darauf, welcher Mandant sie gesendet hat:

| Der Mandant der Person | Rollen, die sie erhält |
| --- | --- |
| hat eine eigene Zuordnung (`tenant-role-map`) | die aus dieser Zuordnung, keine anderen |
| steht in `admin-tenants` | alle aus der gemeinsamen Rollenzuordnung (`role-map`, sonst `sso.role-map`) |
| steht nur in `allowed-tenants` | die aus der gemeinsamen Rollenzuordnung, **ohne Administratorrollen** |
| ist durch `*` zugelassen und nirgends genannt | nur `sso.default-role` |

```properties
sso.registration.entra.allowed-tenants=<your tenant id>,<partner tenant id>
sso.registration.entra.role-map.bi-admins=Administrator
sso.registration.entra.role-map.bi-authors=Report Author
# die eigenen Administratoren
sso.registration.entra.admin-tenants=<your tenant id>
# die Gruppen des Partners haben ihre eigene Bedeutung
sso.registration.entra.tenant-role-map.<partner tenant id>.consultants=Business Analyst
```

- **Administratorrollen** sind `Administrator` (oder der Name dieser Rolle auf Ihrem Server) und jede Rolle mit
  der Berechtigung „Sicherheit verwalten“. Kann Helix diese Berechtigung nicht nachsehen, erhält die Person nur
  die Standardrolle, und das Protokoll nennt den Grund.
- `admin-tenants` nimmt Mandanten-IDs, nicht `*`. Wer dort steht, dessen Administratoren entscheiden mit, wer
  Helix verwaltet. Eine Administratorrolle in der eigenen Zuordnung eines Mandanten zählt ebenfalls.
- Sollen bei `*` einzelne Mandanten die gemeinsame Zuordnung erhalten, nennen Sie sie daneben:
  `allowed-tenants=*,<partner tenant id>`. Ein Eintrag in `tenant-domains` genügt dafür nicht.
- Die Regeln gelten auch für die Rollen, die von der letzten Anmeldung einer Person behalten werden und die ihre
  Zeitpläne und Zugriffstoken verwenden. Rollen, die Sie einem lokalen Konto in Helix selbst gegeben haben,
  bleiben unberührt.
- Bei nur einem zugelassenen Mandanten gilt das alles nicht: Seine Rollenzuordnung zählt vollständig.

**Bevor Sie** auf eine Version mit CWBA-402 **aktualisieren**, wenn sich mehrere Mandanten anmelden dürfen:

1. Ergänzen Sie `sso.registration.<id>.admin-tenants=<Ihre Mandanten-ID>` in `sso.properties`. Ältere Versionen
   ignorieren die Zeile, Sie können das also vorab tun. **Ohne sie verlieren alle, die sich über Entra anmelden,
   ihre Administratorrollen**, auch Ihre eigenen Administratoren.
2. Prüfen Sie, ob Sie sich mit einem lokalen Administratorkonto anmelden können (`/pentaho/Login?local=1`). Es
   ist nicht betroffen, und Sie können die Zeile damit auch später ergänzen. Starten Sie den Server nach dem
   Bearbeiten der Datei neu.
3. Wenn Sie `allowed-tenants=*` verwenden: Nicht genannte Mandanten erhalten jetzt nur noch die Standardrolle.
   Ergänzen Sie die IDs derer, die die gemeinsame Rollenzuordnung behalten sollen, wie oben.

Fehlt die Zeile, enthält `pentaho.log` beim Start einen Fehler mit der Zeile, die Sie ergänzen müssen.

#### Woran Helix Entra-Benutzer erkennt

Helix bindet jeden Entra-Benutzer an seine Mandanten-ID (`tid`) und Objekt-ID (`oid`), die Microsoft nie
ändert oder neu vergibt, und nicht an seinen Namen. Das gilt auch für Registrierungen mit einem Mandanten.

- **In Entra umbenannt:** Die Person behält ihren Helix-Benutzernamen, ihren Basisordner, ihre Zeitpläne
  und Berechtigungen. Im Protokoll steht `signs in as '<Helix-Benutzer>'`.
- **Ein Name geht an jemand anderen:** Die neue Person wird abgelehnt, weil der Name noch seinem ersten
  Benutzer gehört. Entfernen Sie den SSO-Benutzer nicht, nur um sie hereinzulassen: Das gibt den Namen
  frei, und die neue Person bekäme die Dateien und Berechtigungen der alten.
- **Benutzer aus der Zeit vor dieser Version** waren über `sub` gebunden. Helix ergänzt `tid` und `oid`
  bei ihrer nächsten Anmeldung, wenn `sub` übereinstimmt. Sie müssen nichts tun. Gibt `tenant-domains` den
  Namen einem anderen Mandanten, wird die Anmeldung stattdessen abgelehnt, weil ihn der falsche Mandant
  beansprucht haben könnte: Prüfen Sie den Benutzer und entfernen Sie ihn dann, um den Namen freizugeben.
- **Eine neue App-Registrierung (Client-ID):** Die Personen behalten ihre Konten, müssen aber neue
  Zugriffstoken erstellen.
- **Der Scope `profile` ist erforderlich** (er gehört zu den Standard-`scopes`): Ohne ihn sendet Entra
  keine `oid`. Eine Registrierung mit mehreren Mandanten lehnt dann neue Benutzer ab und auch Benutzer, die
  schon an eine `oid` gebunden sind.
- **`sso.user-store=none`:** Helix merkt sich niemanden, daher zählt jede Anmeldung als erste. Bei mehr
  als einem zugelassenen Mandanten brauchen Sie `tenant-domains`: Ohne diese Einstellung wird jede
  Anmeldung abgelehnt, auch bei verknüpften Konten, und `pentaho.log` enthält beim Start einen Fehler.
  `allow-unlisted-domains=true` lässt neue Namen zu, aber keine Namen, die Ihr konfigurierter Anbieter
  (zum Beispiel LDAP) schon kennt.

### Google

1. Google Cloud Console: **APIs & Services > Credentials > Create credentials > OAuth client ID**, Typ
   *Web application*. Fügen Sie die Weiterleitungs-URI von oben hinzu. Richten Sie zuerst den
   Zustimmungsbildschirm ein; nur für Mitarbeitende stellen Sie ihn auf *Internal* (Google Workspace).
2. In `sso.properties`:

   ```properties
   sso.registration.google.provider=google
   sso.registration.google.display-name=Google
   sso.registration.google.client-id=<client id>.apps.googleusercontent.com
   sso.registration.google.client-secret=env:HELIX_SSO_GOOGLE_SECRET
   sso.registration.google.allowed-domains=example.com
   ```

3. Der Benutzername ist die bestätigte E-Mail-Adresse (Google sendet keinen `preferred_username`).
4. **`allowed-domains` ist bei Google Pflicht:** Alle Google-Konten haben denselben Aussteller, ohne die
   Liste könnte sich also jede Person mit einem Google-Konto anmelden. Helix lädt eine
   Google-Registrierung ohne diese Einstellung nicht. Listen Sie Ihre Google-Workspace-Domains
   auf. Nur Konten, die zu einem dieser Workspaces gehören, dürfen sich anmelden (Helix prüft den Claim `hd`
   in Googles ID-Token):
   - **Ein privates Google-Konto wird abgelehnt, auch mit einer Adresse in Ihrer Domain.** Jede Person kann
     eines mit ihrer Firmenadresse anlegen und behält es, wenn sie geht. Sie sieht dann „Dieses Google-Konto
     kann hier nicht verwendet werden. Melden Sie sich mit Ihrem Firmenkonto an.“
   - Steht `gmail.com` in der Liste, darf sich jedes private Gmail-Konto anmelden.
   - Hat Ihre Organisation mehrere Domains, nennt das Protokoll bei einer Ablehnung die, die Google sendet:
     `has an account of the Google Workspace '...'`. Ergänzen Sie diese.
   - `allowed-domains=*` lässt jedes Google-Konto zu: Verwenden Sie das nur bewusst.

   Haben sich bisher Personen mit privaten Konten angemeldet, lesen Sie
   [Aktualisieren](#aktualisieren-google-anmeldung-nur-mit-firmenkonten).
5. Google sendet **keine Gruppen**, daher erhält jeder Google-Benutzer `sso.default-role` und nichts
   weiter. Die Rollen von SSO-Benutzern lassen sich unter **Verwaltung > Benutzer** nicht ändern. Um
   jemandem mehr zu geben, tragen Sie die Person
   [in den Einstellungen ein](#rollen-für-namentlich-genannte-google-benutzer), oder binden Sie Google
   Workspace über einen anderen Identitätsanbieter an, der Gruppen sendet.
6. Google hat keinen Abmelde-Endpunkt: Die Abmeldung von Helix meldet die Person nicht von Google ab.

#### Aktualisieren: Google-Anmeldung nur mit Firmenkonten

Vor CWBA-414 akzeptierte Helix auch ein privates Google-Konto mit einer Adresse in einer zugelassenen Domain.
Es wird jetzt abgelehnt. Nach der Aktualisierung:

- **Suchen Sie im Protokoll danach:** `is a personal Google account, not a Google Workspace account`.
- **Wer noch bei Ihnen arbeitet**, muss das Firmenkonto verwenden. Für Helix ist das ein anderes Konto mit
  demselben Namen; [entfernen Sie daher zuerst den SSO-Benutzer](#sso-benutzer-verwalten). Die Dateien
  bleiben. Die Zeitpläne laufen ohne Rollen, bis sich die Person wieder anmeldet, und sie muss neue
  Zugriffstoken erstellen.
- **Wer gegangen ist:** Entfernen Sie auch diesen SSO-Benutzer. Die abgelehnte Anmeldung beendet weder
  Zugriffstoken noch Zeitpläne; mit dem Entfernen fallen die Token und die Rollen weg.

#### Rollen für namentlich genannte Google-Benutzer

```properties
sso.registration.google.user-roles.gina@example.com=Report Author,Power User
sso.registration.google.user-roles.gus@example.com=Business Analyst
```

Bearbeiten Sie die Einträge in der Datei und starten Sie den Server neu. Ab der nächsten Anmeldung erhält
jede Person diese Rollen zusätzlich zu `sso.default-role`.

- Die Adresse muss mit der von Google gesendeten übereinstimmen; Groß- und Kleinschreibung spielen keine
  Rolle. Google muss sie als bestätigt kennzeichnen, und es muss ein Google-Workspace-Konto oder eine
  Gmail-Adresse sein. Mit `allowed-domains=*` melden sich Personen mit jeder anderen Adresse ohne die
  Rollen an: Google kann nicht wissen, ob das Postfach einen neuen Besitzer hat.
- Ein Eintrag gilt nur für die Google-Registrierung, für die er geschrieben ist. Der Benutzername muss die
  E-Mail-Adresse sein (bei Google der Standard), und `sso.user-store` muss `repository` sein.
- **Die Rolle Administrator lässt sich so nicht vergeben.** Ein Eintrag bleibt in der Datei, wenn eine
  Person geht, und ihre Adresse kann an jemand anderen gehen. Verwenden Sie ein lokales Administratorkonto
  oder Gruppen eines anderen Identitätsanbieters. Seien Sie bei anderen Rollen mit der Berechtigung
  „Sicherheit verwalten“ ebenso vorsichtig: Diese verhindert Helix nicht.
- Ein Rollenname, den der Server nicht kennt, wird beim Start in `pentaho.log` gemeldet. Rollennamen müssen
  genau übereinstimmen.
- **Entfernen Sie einen Eintrag**, verliert die Person die Rollen bei ihrer nächsten Anmeldung. Bis dahin
  behalten ihre Zeitpläne und Zugriffstoken sie. Damit das sofort geschieht, [entfernen Sie auch den
  SSO-Benutzer](#sso-benutzer-verwalten).
- **Wenn jemand geht, entfernen Sie den Eintrag, starten den Server neu und entfernen erst dann den
  SSO-Benutzer.** Solange es den SSO-Benutzer gibt, wird ein neuer Besitzer der Adresse abgelehnt. Ist er
  entfernt, kann sich die nächste Person mit dieser Adresse anmelden und bekäme die Rollen eines noch
  vorhandenen Eintrags.

### Okta

1. **Applications > Create App Integration > OIDC > Web Application**. Fügen Sie die
   Weiterleitungs-URI und die Weiterleitungs-URI nach der Abmeldung von oben hinzu.
2. Gruppen: Fügen Sie auf Ihrem Autorisierungsserver (**Security > API > default > Claims**) einen
   Claim `groups` hinzu, im ID-Token enthalten, Werttyp *Groups*, mit einem Filter wie *Starts with*
   `helix-`.
3. In `sso.properties`:

   ```properties
   sso.registration.okta.provider=okta
   sso.registration.okta.domain=example.okta.com
   sso.registration.okta.authorization-server=default
   sso.registration.okta.client-id=<client id>
   sso.registration.okta.client-secret=env:HELIX_SSO_OKTA_SECRET
   ```

   Lassen Sie `authorization-server` weg, um den Org-Autorisierungsserver
   (`https://example.okta.com`) zu verwenden; fügen Sie den Gruppen-Claim dann stattdessen auf dem
   Reiter **Sign On** der App hinzu und ergänzen Sie `groups` in `scopes`.

### Auth0

1. **Applications > Create Application > Regular Web Application**. Tragen Sie die Weiterleitungs-URI
   unter *Allowed Callback URLs* und die URI für nach der Abmeldung unter *Allowed Logout URLs* ein.
2. Auth0 sendet standardmäßig keine Gruppen. Fügen Sie eine Post-Login-Action hinzu, die einen Claim mit
   Namensraum setzt, zum Beispiel
   `api.idToken.setCustomClaim('https://helix.example.com/groups', event.authorization.roles)`.
3. In `sso.properties`:

   ```properties
   sso.registration.auth0.provider=auth0
   sso.registration.auth0.domain=example.eu.auth0.com
   sso.registration.auth0.client-id=<client id>
   sso.registration.auth0.client-secret=env:HELIX_SSO_AUTH0_SECRET
   sso.registration.auth0.groups-claim=https://helix.example.com/groups
   ```

   Der Benutzername ist die bestätigte E-Mail-Adresse. Tragen Sie Ihre eigene Domain in `domain` ein,
   falls Sie eine haben.

### Amazon Cognito

1. Im User Pool: **App integration > App clients > Create app client**, Typ *Confidential*, mit
   Client-Geheimnis. Tragen Sie die Weiterleitungs-URI unter *Allowed callback URLs* und die URI für nach
   der Abmeldung unter *Allowed sign-out URLs* ein und erlauben Sie die Scopes `openid profile email`.
2. Cognito legt die Gruppen der Person in `cognito:groups` und den Benutzernamen in
   `cognito:username` ab; die Voreinstellung verwendet beide.
3. In `sso.properties`:

   ```properties
   sso.registration.cognito.provider=cognito
   sso.registration.cognito.user-pool-id=eu-west-1_AbCdEf123
   sso.registration.cognito.client-id=<app client id>
   sso.registration.cognito.client-secret=env:HELIX_SSO_COGNITO_SECRET
   ```

   Die Region ergibt sich aus der Pool-ID. Die gehostete Abmeldung von Cognito ist keine
   OpenID-Connect-Abmeldung, daher beendet die Abmeldung von Helix die Cognito-Sitzung nicht.

### Jeder andere OpenID-Connect-Anbieter

Ping, OneLogin, JumpCloud, IBM Security Verify, Salesforce, GitLab und andere: Legen Sie eine
OIDC-Webanwendung mit den Werten aus der Tabelle oben an und setzen Sie `issuer-uri`: die Adresse, unter
der das Discovery-Dokument liegt, ohne `/.well-known/openid-configuration`. Wenn der Anbieter Benutzer
oder Gruppen in anderen Claims liefert, setzen Sie für diesen Anbieter `user-name-claim` und
`groups-claim`. Anbieter, die nur OAuth 2.0 ohne OpenID Connect beherrschen (zum Beispiel GitHub),
werden nicht unterstützt.

### Ein privater Schlüssel statt eines Client-Geheimnisses

Helix kann sich beim Identitätsanbieter mit einem privaten Schlüssel und Zertifikat ausweisen
(`private_key_jwt`) statt mit einem Client-Geheimnis. Microsoft empfiehlt das für Entra; Keycloak, Okta und
Auth0 unterstützen es ebenfalls. Der Schlüssel verlässt den Server nie: Helix sendet eine damit signierte
kurze Erklärung, die für jede Anmeldung neu entsteht und eine Minute gilt.

1. **Erstellen Sie eine Schlüsseldatei.** Helix liest ein Format: PKCS#12 (`.p12` oder `.pfx`) mit Passwort,
   mit genau einem RSA-Schlüssel von mindestens 2048 Bit und seinem Zertifikat. So erstellen Sie beides neu:

   ```sh
   umask 077
   openssl req -x509 -newkey rsa:2048 -days 365 -subj "/CN=helix" -keyout client.key -out client.crt
   openssl pkcs12 -export -inkey client.key -in client.crt -out client.p12
   ```

   Haben Sie Schlüssel und Zertifikat schon als PEM-Dateien, brauchen Sie nur den letzten Befehl. `openssl`
   fragt nach den Passwörtern, damit sie nicht im Verlauf der Shell landen; schreiben Sie sie nicht in den
   Befehl. Löschen Sie `client.key`, sobald `client.p12` funktioniert.
2. **Legen Sie `client.p12` auf den Server**, außerhalb der eigenen Ordner von Helix, zum Beispiel nach
   `/etc/helix/sso/`. Nur das Konto des Servers darf die Datei lesen:
   `chown <Konto des Servers> client.p12 && chmod 400 client.p12`. Helix lehnt eine Datei ab, die alle auf
   dem Rechner lesen können oder die ihre Gruppe ändern kann, ebenso eine in `pentaho-solutions/system` oder
   in der Webanwendung. Unter Windows kann Helix das nicht prüfen: Setzen Sie die Berechtigungen selbst.
3. **Registrieren Sie das Zertifikat** (`client.crt`, nie die `.p12`-Datei) beim Identitätsanbieter:
   - *Entra:* **Certificates & secrets > Certificates > Upload certificate**.
   - *Keycloak:* Wählen Sie auf dem Reiter **Credentials** des Clients **Signed JWT** und importieren Sie
     das Zertifikat auf dem Reiter **Keys**.
   - *Okta, Auth0:* Registrieren Sie den öffentlichen Schlüssel wie in deren Dokumentation beschrieben.
     Erhält der Schlüssel dort eine ID, setzen Sie diese als `client-key-id`.
4. **Ersetzen Sie in `sso.properties`** die Zeile mit `client-secret`:

   ```properties
   sso.registration.entra.client-auth=private_key_jwt
   sso.registration.entra.client-key=/etc/helix/sso/client.p12
   sso.registration.entra.client-key-password=env:HELIX_SSO_KEY_PASSWORD
   ```

   Starten Sie den Server neu. In `pentaho.log` steht dann `client key of 'entra' (...): in use, certificate
   valid until ...`.

**Lässt sich der Schlüssel nicht verwenden**, ist die Anmeldung über diesen Anbieter nicht verfügbar, und das
Protokoll nennt den Grund. Helix weicht nie auf ein Client-Geheimnis aus. Andere Anbieter und lokale Konten
funktionieren weiter.

**So ersetzen Sie den Schlüssel ohne Ausfall:**

1. Erstellen Sie eine neue Schlüsseldatei **mit demselben Passwort** und registrieren Sie ihr Zertifikat beim
   Identitätsanbieter zusätzlich zum alten.
2. Ersetzen Sie die Datei auf dem Server: Kopieren Sie die neue daneben, setzen Sie Besitzer und
   Berechtigungen und benennen Sie sie dann auf den alten Namen um. Helix bemerkt das bei der nächsten
   Anmeldung, ohne Neustart. Es wechselt nur, wenn der neue Schlüssel zu seinem Zertifikat passt und das
   Zertifikat jetzt gültig ist. Sonst behält es den alten Schlüssel und protokolliert einen Fehler.
3. Meldet das Protokoll, dass das neue Zertifikat verwendet wird, entfernen Sie das alte beim
   Identitätsanbieter.

Ein Anbieter, der nur ein Zertifikat je Client hält, wie Keycloak bei einem importierten, lehnt Anmeldungen
zwischen den beiden Änderungen ab: Nehmen Sie sie direkt nacheinander vor.

Ab 30 Tage vor dem Ablauf des verwendeten Zertifikats protokolliert Helix einmal am Tag eine Warnung, wenn
sich jemand anmeldet, und beim Start.

## In der Konsole konfigurieren

Unter **Verwaltung > Single Sign-on** ändern Sie in der Helix-Konsole die gängigsten Einstellungen, ohne
Dateien zu bearbeiten oder den Server neu zu starten. Der Reiter erscheint nur, wenn das Plugin
installiert ist, und nur für Benutzer mit der Berechtigung „Sicherheit verwalten“.

- **Identitätsanbieter:** hinzufügen, bearbeiten und entfernen. Wählen Sie den **Anbieter**
  (Microsoft Entra ID, Google, Okta, Auth0, Amazon Cognito, Keycloak oder ein anderer
  OpenID-Connect-Anbieter) und füllen Sie seine eigenen Felder aus, etwa den Entra-Mandanten oder die
  Okta-Domain: Helix ermittelt den Aussteller und zeigt ihn an. **Wer sich anmelden darf** legt die
  zulässigen Domains (bei Google Pflicht) und die zulässigen Entra-Mandanten (mit `organizations` oder
  `common` Pflicht) fest. Bei mehreren Mandanten legt **Benutzernamen nach Mandant** `tenant-domains` fest,
  ein Kontrollkästchen `allow-unlisted-domains`. Haben Mandanten in der Datei eigene Rollenzuordnungen, sagt
  das ein Hinweis: Die Zeilen unter **Rollen** zählen für sie nicht. **Erweitert** enthält die Benutzernamen- und Gruppen-Claims, das Ersetzen der
  Aussteller-URL und `trust-unverified-email`. **Verbindung testen** prüft, ob der Server das
  Discovery-Dokument und die Signaturschlüssel des Ausstellers lesen kann. Client-ID und
  Client-Geheimnis prüft es nicht: Melden Sie sich dafür einmal an.
- **Client-Geheimnis:** eine von drei Möglichkeiten:
  - eine Umgebungsvariable auf dem Server; empfohlen, weil das Geheimnis so in keiner Datei steht.
    Setzen Sie sie vor dem Start des Servers;
  - das Geheimnis selbst, verschlüsselt (`ENC:…`) in `sso.properties` gespeichert und nie wieder
    angezeigt;
  - keines, für einen öffentlichen Client.

  Einen [privaten Schlüssel](#ein-privater-schlüssel-statt-eines-client-geheimnisses) richten Sie in der Datei
  ein. Die Seite zeigt ihn als **Privater Schlüssel (in der Datei eingetragen)** und behält ihn; jede andere
  Auswahl entfernt beim Speichern seine Einstellungen.
- **Rollen:** die Rolle, die jede Single-Sign-on-Person erhält, und welche Helix-Rollen jede Gruppe beim
  Identitätsanbieter vergibt. Bei mehr als einem Anbieter wählen Sie für jede Zeile den **Anbieter**
  oder *Alle Anbieter*. Ein Anbieter mit eigenen Zeilen verwendet nur diese; die Seite warnt, wenn sich
  zwei oder mehr Anbieter die Zeilen für alle Anbieter teilen.
- **Anmeldeseite:** direkt zum Identitätsanbieter weiterleiten (bei genau einem Anbieter).

**Speichern** prüft die Einstellungen so, wie es der Server beim Start täte. Ist etwas falsch, sagt es,
was, und speichert nichts. Gespeicherte Einstellungen gelten ab der nächsten Anmeldung; bereits
angemeldete Personen bleiben angemeldet. Hat zwischendurch jemand anderes gespeichert, fordert Helix Sie
auf, die Seite neu zu laden, statt dessen Änderungen zu überschreiben.

Die Seite schreibt nur die Zeilen neu, die sie verwaltet, und lässt den Rest von `sso.properties` so,
wie Sie ihn geschrieben haben, einschließlich Kommentaren: Dienstkonten, `sso.link`,
`graph-groups`, `graph-host`, `user-roles`, `client-auth`, `client-key`, `admin-tenants`, `tenant-role-map`
sowie die Einstellungen für Benutzer, Token und reservierte Namen bearbeiten Sie in der Datei. Beim Speichern
eines Anbieters über die Seite werden Voreinstellungsfelder entfernt, die dieser Anbieter nicht verwendet.

## Das Plugin konfigurieren: alle Einstellungen

Alle Einstellungen stehen in `system/helix-sso/sso.properties`. Nach dem Bearbeiten der Datei von Hand
starten Sie den Server neu. Die Konsolenseite oben wendet ihre eigenen Änderungen sofort an. Zwei
Einstellungen brauchen immer einen Neustart: `sso.user-store` und `sso.post-login-url`.

### Identitätsanbieter

| Einstellung | Standard | Wirkung |
| --- | --- | --- |
| `sso.registrations` | (keine) | Durch Kommas getrennte IDs der Identitätsanbieter, aus Buchstaben, Ziffern, `_` und `-`. Jede ID erscheint in den URLs oben und erhält eine eigene Schaltfläche **Mit … anmelden**. |
| `sso.registration.<id>.display-name` | die ID | Der Name auf der Schaltfläche: „Mit *Firmenanmeldung* anmelden“. |
| `sso.registration.<id>.show-on-sign-in` | `true` | `false` entfernt die Schaltfläche des Anbieters von der Anmeldeseite. Sonst ändert sich nichts: seine eigene Anmeldeadresse (`/pentaho/oauth2/authorization/<id>`) und seine Bearer-Token funktionieren weiter. |
| `sso.registration.<id>.provider` | `oidc` | Eine Voreinstellung: `entra` (auch `azure`), `google`, `okta`, `auth0`, `cognito`, `keycloak` oder `oidc` für jeden anderen Anbieter. Eine Voreinstellung ermittelt den Aussteller aus den Einstellungen unten und wählt die Claims, die dieser Anbieter sendet. |
| `sso.registration.<id>.issuer-uri` | aus der Voreinstellung; sonst Pflicht | Der Aussteller des Identitätsanbieters (http oder https). Helix liest sein Discovery-Dokument bei der ersten Verwendung, der Server startet also auch, wenn der Anbieter nicht erreichbar ist. Wenn gesetzt, hat sie Vorrang vor der Voreinstellung. |
| `sso.registration.<id>.tenant` | (entra: Pflicht) | Die Entra-Verzeichnis-ID (Mandanten-ID) oder eine bestätigte Domain; `organizations` oder `common` für mehrere Mandanten. |
| `sso.registration.<id>.authority-host` | `login.microsoftonline.com` | Nationale Entra-Clouds: `login.microsoftonline.us`, `login.partner.microsoftonline.cn`. |
| `sso.registration.<id>.domain` | (okta, auth0: Pflicht) | Die Okta- oder Auth0-Domain, etwa `example.okta.com`. |
| `sso.registration.<id>.authorization-server` | (keiner) | Okta: ein eigener Autorisierungsserver, etwa `default`. |
| `sso.registration.<id>.user-pool-id` | (cognito: Pflicht) | Die Cognito-User-Pool-ID, etwa `eu-west-1_AbCdEf123`. `region` ersetzt die daraus entnommene Region. |
| `sso.registration.<id>.base-url`, `.realm` | (keycloak: Pflicht) | Die Adresse des Keycloak-Servers und der Realm. |
| `sso.registration.<id>.user-name-claim` | der der Voreinstellung, sonst `sso.user-name-claim` | Der Claim, der für diesen Anbieter zum Benutzernamen wird (Google, Auth0: `email`; Cognito: `cognito:username`). |
| `sso.registration.<id>.groups-claim` | der der Voreinstellung, sonst `sso.groups-claim` | Der Gruppen-Claim für diesen Anbieter (Cognito: `cognito:groups`). Ein Name mit Namensraum (`https://example.com/groups`) wird unverändert gelesen; ein Name mit Punkten, der kein Claim ist, wird in verschachtelte Claims verfolgt (`realm_access.roles`). |
| `sso.registration.<id>.allowed-domains` | alle; bei Google Pflicht | Nur Benutzer dieser Domains dürfen sich anmelden: bei Google Konten eines Google Workspace mit einer dieser Domains, keine privaten Konten mit einer solchen Adresse (`gmail.com` lässt private Gmail-Konten zu); bei anderen Anbietern die Domain einer bestätigten E-Mail-Adresse. `*` lässt alle zu. |
| `sso.registration.<id>.allowed-tenants` | alle; bei Entra mit mehreren Mandanten Pflicht | Nur Benutzer dieser Entra-Mandanten-IDs (`tid`) dürfen sich anmelden. `*` lässt alle zu. |
| `sso.registration.<id>.tenant-domains.<tenant id>` | (keine); nötig bei mehreren Entra-Mandanten | Die Domains der Benutzernamen, die zu diesem Mandanten gehören, durch Kommas getrennt. Nur dieser Mandant darf einen solchen Namen erstmals verwenden. Eine Domain kann nur zu einem Mandanten gehören. |
| `sso.registration.<id>.allow-unlisted-domains` | `false` | Bei mehreren Entra-Mandanten neue Namen außerhalb von `tenant-domains` von dem zugelassenen Mandanten akzeptieren, der sie zuerst sendet. Gilt nie für bestehende lokale Konten. |
| `sso.registration.<id>.graph-groups` | `false` | Entra: die Gruppen von Personen in mehr als 200 Gruppen aus Microsoft Graph lesen. Siehe [Gruppen aus Microsoft Graph lesen](#gruppen-aus-microsoft-graph-lesen). In der Datei bearbeiten. |
| `sso.registration.<id>.graph-host` | aus der Anmeldeadresse | Entra: die Microsoft-Graph-Adresse für `graph-groups`. Nur Microsofts eigene Adressen werden akzeptiert. Nötig für die DoD-Cloud der US-Regierung. In der Datei bearbeiten. |
| `sso.registration.<id>.trust-unverified-email` | `false` | Mit `user-name-claim=email` auch eine Adresse akzeptieren, die der Anbieter nicht als `email_verified` kennzeichnet. Lassen Sie das aus, außer der Anbieter sendet nur Adressen, die er selbst kontrolliert. Damit zählt auch die Domain einer unbestätigten E-Mail-Adresse für `allowed-domains`. |
| `sso.registration.<id>.client-id` | Pflicht | Die Client-ID vom Identitätsanbieter. |
| `sso.registration.<id>.client-secret` | (keines) | Das Client-Geheimnis, oder `env:NAME`, um es aus der Umgebungsvariablen `NAME` zu lesen (empfohlen). Ein Wert `ENC:…` ist mit dem Passwortdienst des Servers verschlüsselt; die Konsole schreibt solche Werte. Lassen Sie es bei einem öffentlichen Client weg: Dann wird PKCE verwendet. |
| `sso.registration.<id>.client-auth` | `client_secret` | `private_key_jwt` meldet Helix beim Anbieter mit einer Schlüsseldatei statt mit einem Geheimnis an. Siehe [Ein privater Schlüssel statt eines Client-Geheimnisses](#ein-privater-schlüssel-statt-eines-client-geheimnisses). In der Datei bearbeiten, wie die nächsten drei. |
| `sso.registration.<id>.pkce` | `true` | Jede Anmeldung sendet eine PKCE-Challenge (S256) und der Code-Austausch den zugehörigen Verifier, auch für einen Client mit Geheimnis oder Schlüssel. `false` lässt sie weg, nur für einen Anbieter, der die zusätzlichen Parameter ablehnt; das Serverprotokoll meldet es beim Start. Ein öffentlicher Client (ohne Geheimnis) verwendet immer PKCE. |
| `sso.registration.<id>.client-key` | (private_key_jwt: Pflicht) | Der vollständige Pfad der PKCS#12-Datei. |
| `sso.registration.<id>.client-key-password` | (private_key_jwt: Pflicht) | Das Passwort der Datei: `env:NAME` (empfohlen) oder ein Wert `ENC:…`. |
| `sso.registration.<id>.client-key-id` | (keine) | Die ID des Schlüssels beim Anbieter (`kid`), falls er eine braucht. |
| `sso.registration.<id>.scopes` | `openid,profile,email` | Muss `openid` enthalten. |
| `sso.registration.<id>.bearer-audience` | aus | Zugriffstoken dieses Anbieters an der REST-API akzeptieren. Siehe [Dienste, die die API aufrufen](#dienste-die-die-api-mit-token-des-identitätsanbieters-aufrufen). |
| `sso.registration.<id>.bearer-issuers` | (keine) | Weitere Aussteller (`iss`) der Zugriffstoken dieses Anbieters, durch Kommas getrennt, mit denselben Schlüsseln signiert. Bei mehreren Entra-Mandanten steht `{tenantid}` für die Mandanten-ID. Erfordert `bearer-audience`. In der Datei bearbeiten. |
| `sso.registration.<id>.service-account.<client id>` | (keiner) | Der Helix-Benutzer, als der das Client-Credentials-Token eines Dienstes handelt. Erfordert `bearer-audience`. |

### Benutzer und Rollen

| Einstellung | Standard | Wirkung |
| --- | --- | --- |
| `sso.user-name-claim` | `preferred_username` | Der Claim, der zum Helix-Benutzernamen wird, für Anbieter, deren Voreinstellung oder Registrierung keinen nennt. **Er ist dauerhaft:** Basisordner, Dateibesitzer, Zeitpläne und Berechtigungen verwenden ihn; ändern Sie ihn also nicht, nachdem sich Personen angemeldet haben. |
| `sso.groups-claim` | `groups` | Der Claim mit den Gruppen der Person, für Anbieter, deren Voreinstellung oder Registrierung keinen nennt. |
| `sso.default-role` | `Authenticated` | Jede SSO-Person erhält diese Rolle. |
| `sso.registration.<id>.user-roles.<email>` | (keine) | Google: die Helix-Rollen für die Person mit dieser bestätigten E-Mail-Adresse, durch Kommas getrennt, zusätzlich zu `sso.default-role`. Nie die Rolle Administrator. Siehe [Rollen für namentlich genannte Google-Benutzer](#rollen-für-namentlich-genannte-google-benutzer). In der Datei bearbeiten. |
| `sso.registration.<id>.tenant-role-map.<tenant id>.<group>` | (keine) | Bei mehreren Entra-Mandanten: die eigene Rollenzuordnung dieses Mandanten. Er verwendet dann nur diese. Siehe [Rollen aus mehreren Mandanten](#rollen-aus-mehreren-mandanten). In der Datei bearbeiten. |
| `sso.registration.<id>.admin-tenants` | (keine) | Bei mehreren Entra-Mandanten: die Mandanten-IDs, deren Personen auch die Administratorrollen der gemeinsamen Rollenzuordnung erhalten. Ohne sie erhält sie niemand. In der Datei bearbeiten. |
| `sso.registration.<id>.role-map.<group>` | (keine) | Die eigene Rollenzuordnung dieses Anbieters, geschrieben wie `sso.role-map`. **Ein Anbieter mit eigener Zuordnung verwendet nur diese**, sodass ein Gruppenname, den ein anderer Anbieter senden kann, nie Rollen vergibt, die für diesen gedacht sind. Verwenden Sie sie, sobald Sie mehr als einen Anbieter haben. |
| `sso.role-map.<group>` | (keine) | Die Helix-Rollen für eine Gruppe beim Identitätsanbieter, durch Kommas getrennt, für jeden Anbieter ohne eigene Zuordnung. **Diese Anbieter teilen sie sich:** Jeder von ihnen, der eine Gruppe mit einem zugeordneten Namen sendet, erhält diese Rollen, und Helix protokolliert beim Start eine Warnung, wenn sich zwei oder mehr sie teilen. Ein einfacher Schlüssel (`helix-admins`) passt auf das letzte Pfadsegment der Gruppe. Ein Schlüssel, der mit `/` beginnt, passt nur auf genau diesen Pfad (`sso.role-map./corp/helix-admins`). Leerzeichen maskieren: `sso.role-map.data\ team=Report Author`. |
| `sso.reserved-user-names` | `admin` | Namen, mit denen sich SSO nie anmelden darf (Groß-/Kleinschreibung egal). **Tragen Sie hier Ihr Notfallkonto ein.** Der Name des Repository-Administrators (`pentahoRepoAdmin`) wird immer abgelehnt, auch wenn er hier nicht steht. |
| `sso.link.<id>` | (keine) | Bestehende lokale Konten, als die sich dieser Anbieter anmelden darf. Siehe [Eine bestehende Installation umstellen](#eine-bestehende-installation-auf-sso-umstellen). |
| `sso.user-store` | `repository` | Wo SSO-Benutzer gespeichert werden, damit Zeitpläne, Freigaben und Benutzerauswahlen sie auch kennen, während sie abgemeldet sind. Verwenden Sie `none` nur, wenn Ihr konfigurierter Anbieter (zum Beispiel LDAP) bereits jeden SSO-Benutzer und seine Rollen kennt. |

### Anmeldeseite

| Einstellung | Standard | Wirkung |
| --- | --- | --- |
| `sso.auto-redirect` | `false` | Bei genau einem auf der Anmeldeseite angezeigten Anbieter führt `/pentaho/Login` direkt zu ihm; ausgeblendete zählen nicht, und ohne angezeigten Anbieter zeigt die Seite das Passwortformular. `/pentaho/Login?local=1` zeigt immer das Passwortformular. |
| `sso.post-login-url` | `/console/home` | Wohin Personen nach der Anmeldung kommen, wenn sie nicht auf dem Weg zu einer anderen Seite waren. Das klassische `/Home` funktioniert weiter: Es leitet zur Helix-Konsole weiter. |

### Einstellungen für Zugriffstoken

| Einstellung | Standard | Wirkung |
| --- | --- | --- |
| `sso.tokens.enabled` | `true` | Benutzer dürfen persönliche Zugriffstoken erstellen. |
| `sso.tokens.default-days` | `90` | Die standardmäßig angebotene Laufzeit. |
| `sso.tokens.max-days` | `365` | Die längste erlaubte Laufzeit (1 bis 3650). |
| `sso.tokens.max-per-user` | `10` | Wie viele Token ein Benutzer haben darf. |

### Beispiel

```properties
sso.registrations=company
sso.registration.company.display-name=Firmenanmeldung
sso.registration.company.issuer-uri=https://idp.example.com/realms/staff
sso.registration.company.client-id=helix-server
sso.registration.company.client-secret=env:HELIX_SSO_COMPANY_SECRET
sso.role-map.bi-admins=Administrator
sso.role-map.bi-authors=Report Author,Power User
sso.role-map.bi-readers=Business Analyst
sso.reserved-user-names=admin,breakglass
```

Setzen Sie die Umgebungsvariable für den Serverprozess, etwa in `start-pentaho.sh` oder in Ihrem
Dienstmanager, statt das Geheimnis in die Datei zu schreiben.

## Rollen und Berechtigungen

Zugeordnete Rollen haben genau die Berechtigungen, die sie unter **Verwaltung > Berechtigungen** haben;
SSO fügt keine hinzu. Die Standardberechtigungen der Rollen überraschen viele:

- **Business Analyst** kann keine Inhalte planen („Inhalt planen“).
- Weder **Business Analyst** noch **Report Author** hat „Inhalt erstellen“, daher kann ein geplanter
  Bericht seine Ausgabe nicht speichern.

Ordnen Sie Ihre Gruppen also Rollen mit den nötigen Berechtigungen zu, oder geben Sie diesen Rollen die
Berechtigungen. Rollen werden bei jeder Anmeldung aktualisiert: Eine Gruppenänderung beim
Identitätsanbieter gilt ab der nächsten Anmeldung, für Zugriffstoken der Person sofort.

## Eine bestehende Installation auf SSO umstellen

Standardmäßig lehnt Helix eine SSO-Anmeldung ab, deren Name zu einem bestehenden lokalen Konto gehört
(einem Repository-, LDAP- oder JDBC-Benutzer). Sonst könnte jeder, der seinen Namen beim
Identitätsanbieter selbst wählen kann, die Dateien, Zeitpläne und Berechtigungen dieses Kontos
übernehmen. Die Person sieht „Die Anmeldung per Single Sign-on war nicht möglich“, und `pentaho.log`
nennt den Grund.

So stellen Sie bestehende Benutzer auf SSO um und behalten ihre Basisordner und Dateien:

1. Stellen Sie sicher, dass der Benutzernamen-Claim des Identitätsanbieters **dieselben Namen** liefert,
   die heute verwendet werden. Falls nicht (zum Beispiel UPNs statt Kurznamen), wählen Sie mit
   `sso.user-name-claim` einen anderen Claim oder benennen Sie beim Identitätsanbieter um.
2. Verknüpfen Sie die Konten:
   - einige wenige: `sso.link.<id>=suzy,pat`
   - alle, während der Umstellung: `sso.link.<id>=*`. Das wird bei jedem Start als Warnung
     protokolliert. Reservierte Namen bleiben abgelehnt.
3. Jedes verknüpfte Konto wird an das Konto beim Identitätsanbieter **gebunden**, das sich zuerst damit
   anmeldet (Anbieter und Subjekt; bei Entra Mandanten- und Objekt-ID). Danach kann niemand sonst den
   Namen beanspruchen, auch nicht, solange die Verknüpfung besteht. Bei mehreren Entra-Mandanten muss die
   erste Anmeldung von dem Mandanten kommen, dem `tenant-domains` die Domain des Namens zuordnet. Namen
   ohne Domain lassen sich so nicht verknüpfen: Lassen Sie nur Ihren eigenen Mandanten zu, bis sich diese
   Personen angemeldet haben.
4. Wenn sich alle einmal angemeldet haben, entfernen Sie die Verknüpfung mit `*`.

Verknüpfte Konten behalten ihr lokales Passwort. Entfernen Sie es oder deaktivieren Sie das Konto, wenn
Personen nur noch SSO verwenden sollen.

## SSO-Benutzer verwalten

**Verwaltung > Benutzer** in der Helix-Konsole listet SSO-Benutzer unter **Single-Sign-on-Benutzer** auf.
Bei Auswahl eines Benutzers sehen Sie den verwendeten Identitätsanbieter, die E-Mail-Adresse, die letzte
Anmeldung, die Rollen, die jetzt für ihn gelten, und die Zugriffstoken. Bei Entra-Benutzern sehen Sie
außerdem die Mandanten-ID und die Objekt-ID, an die der Name gebunden ist.

![Ein SSO-Benutzer unter Verwaltung > Benutzer](images/admin-sso-user.png)

**Entfernen** vergisst einen Benutzer:

- er verschwindet aus den Benutzerlisten;
- seine Zeitpläne laufen ohne Rollen, bis er sich wieder anmeldet. Soll ein Zeitplan weiterlaufen,
  übergeben Sie ihn vorher: **Zeitpläne**, den Zeitplan auswählen, **Besitzer ändern…**;
- seine Zugriffstoken werden widerrufen;
- der Name wird von seinem Konto beim Identitätsanbieter gelöst, sodass die nächste Person, die sich
  damit anmeldet, ihn übernimmt (bei mehreren Entra-Mandanten: die nächste Person, die die
  [Domain-Regeln](#microsoft-entra-id-azure-ad) zulassen).

Um jemanden auszusperren, entfernen oder deaktivieren Sie ihn auch beim Identitätsanbieter. Seine
Dateien bleiben im Repository.

SSO-Benutzer werden im Repository unter `/etc/helix-sso/users` gespeichert und sind in
Repository-Sicherungen und -Exporten enthalten.

### SSO-Benutzer mit REST-Aufrufen verwalten

Als Administrator (Basic-Authentifizierung mit einem lokalen Administratorkonto):

```sh
# SSO-Benutzer auflisten
curl -u admin https://<server>/pentaho/plugin/helix-sso/api/users
# (bei Entra-Benutzern nennen tenantId und objectId das Konto, an das sie gebunden sind)
# einen entfernen (gibt den Namen frei und widerruft seine Token)
curl -u admin -X DELETE https://<server>/pentaho/plugin/helix-sso/api/users/<name>
# die Zugriffstoken eines Benutzers auflisten und eines widerrufen
curl -u admin "https://<server>/pentaho/plugin/helix-sso/api/tokens/all?user=<name>"
curl -u admin -X DELETE https://<server>/pentaho/plugin/helix-sso/api/tokens/<token id>
```

Wenn der CSRF-Schutz des Helix-Security-Web-Plugins aktiv ist, brauchen `DELETE`-Aufrufe zusätzlich ein
CSRF-Token von `GET /pentaho/api/csrf/token?url=<die DELETE-Adresse>` (gesendet in dem Header, den die
Antwort nennt).

## Zugriffstoken

Desktop- und Befehlszeilenwerkzeuge können keine Browser-Anmeldung durchführen. Personen erstellen in der
Konsole **persönliche Zugriffstoken** und verwenden sie zusammen mit ihrem Benutzernamen als Passwort.

- Token beginnen mit `hlx_` und werden nur einmal angezeigt, beim Erstellen. Helix speichert nur einen
  Hash.
- Ein Token gilt nur für den Benutzernamen seines Besitzers und nur bis zum Ablauf. Es wird bei
  API-Anfragen mit Basic-Authentifizierung akzeptiert, nie im Anmeldeformular.
- Es verwendet die aktuellen Rollen des Besitzers: Eine Gruppenänderung oder das Entfernen des Benutzers
  gilt sofort.
- Nach 10 fehlgeschlagenen Token-Anmeldungen für einen Benutzer von einer Adresse innerhalb von 15
  Minuten werden Token-Anmeldungen von dieser Adresse abgelehnt, bis die 15 Minuten vorbei sind.
- Mit einem Token lassen sich keine weiteren Token erstellen.

Administratoren können die Token jedes Benutzers auf dessen Karte unter **Verwaltung > Benutzer**
widerrufen. Die Verwendung eines Tokens wird höchstens einmal pro Stunde je Token protokolliert
(`Access token '<name>' used by <user>`), jede Ablehnung mit Benutzer und Adresse. Token-Werte werden
nie protokolliert.

## Dienste, die die API mit Token des Identitätsanbieters aufrufen

Ein Dienst, der bereits Zugangsdaten bei Ihrem Identitätsanbieter hat, kann `/pentaho/api/**` und
`/pentaho/plugin/**` mit `Authorization: Bearer <access token>` aufrufen.

1. Stellen Sie beim Identitätsanbieter sicher, dass die Zugriffstoken des Dienstes eine **Zielgruppe**
   (Audience) für Helix enthalten. In Keycloak fügen Sie dem Client einen *Audience*-Mapper mit der
   eingeschlossenen Client-Zielgruppe `helix-server` hinzu.
2. Setzen Sie `sso.registration.<id>.bearer-audience=helix-server`.
3. Für einen Client-Credentials-Client (Dienstkonto) wählen Sie den Helix-Benutzer, als der er handelt:
   `sso.registration.<id>.service-account.<client id>=svc-reports`. Dieser Benutzer muss existieren (ein
   lokaler Benutzer genügt), und seine Rollen bestimmen, was der Dienst darf.

### Was Sie je Anbieter setzen

| Anbieter | `bearer-audience` | Client-ID für `service-account.<client id>` |
| --- | --- | --- |
| Keycloak | der Client im *Audience*-Mapper | die Client-ID |
| Entra | was im `aud` der Token steht: die Anwendungs-ID (Client-ID) der API oder ihre *Application ID URI* (`api://...`), die nur Token der Version 1.0 enthalten können | die Anwendungs-ID (Client-ID) des Dienstes |
| Cognito | die ID des App-Clients oder die URL des Ressourcenservers, wenn der Dienst ein daran gebundenes Token anfordert | die ID des App-Clients |
| Google | die Zielgruppe, die der Dienst anfordert | die *eindeutige ID* des Dienstkontos (eine Zahl), nicht seine E-Mail-Adresse |
| Auth0, Okta | die Zielgruppe der API | die Client-ID |

- **Entra** stellt Token der Version 1.0 aus, sofern das Manifest der API nicht Version 2 verlangt
  (`accessTokenAcceptedVersion` oder `requestedAccessTokenVersion` ist `2`). Helix akzeptiert beide. In den
  Clouds der US-Regierung und in China nennen Sie den Aussteller der Token der Version 1.0 selbst:
  `sso.registration.<id>.bearer-issuers=<iss des Tokens>`.
- **Entra mit mehreren Mandanten:** Jedes Token muss von dem Mandanten stammen, den es nennt, und dieser muss in
  `allowed-tenants` stehen. Für die Rollen gelten [die Regeln für mehrere
  Mandanten](#rollen-aus-mehreren-mandanten). Mit `allowed-tenants=*` wird ein Dienst nur aus einem Mandanten
  akzeptiert, der in den Einstellungen genannt ist.
- **Cognito:** Es werden nur Zugriffstoken akzeptiert, keine ID-Token.
- **Google:** Googles Zugriffstoken kann nur Google selbst prüfen. Senden Sie stattdessen ein von Google
  signiertes **ID-Token**, wie es ein Dienstkonto mit
  `gcloud auth print-identity-token --audiences=<Zielgruppe>` erhält.

So werden diese Anfragen behandelt:

- Token werden gegen die Signaturschlüssel, den Aussteller, die Zielgruppe und den Ablauf des
  Identitätsanbieters geprüft. Alles andere erhält `401` mit
  `WWW-Authenticate: Bearer error="invalid_token"`.
- **Ein Token gehört nur dann einem Dienst selbst, wenn der Anbieter das sagt**, nicht weil der Benutzername
  fehlt: Bei Entra hat es kein `scp`, und `sub` und `oid` sind gleich; bei Cognito, Google, Okta und Auth0 ist sein Subjekt der Client; bei
  Keycloak ist sein Benutzer `service-account-<client id>`. Das Token einer Person, die denselben Client
  verwendet, erhält nie die Rollen des Dienstes. Ein Token, das weder eindeutig einem Dienst gehört noch eine
  Person nennt, wird abgelehnt.
- Das eigene Zugriffstoken einer Person funktioniert erst, wenn sich diese Person einmal mit demselben
  Konto beim Identitätsanbieter im Browser bei Helix angemeldet hat.
- Die Anmelderegeln des Anbieters gelten auch für das Zugriffstoken einer Person: eine bestätigte
  E-Mail-Adresse, wenn der Benutzername `email` ist, sowie `allowed-domains` und `allowed-tenants`. Das
  Zugriffstoken muss die geprüften Claims enthalten (`email` und `email_verified`, `hd` bei Google,
  `tid` bei Entra), sonst wird es abgelehnt. Manche Anbieter lassen diese Claims in Zugriffstoken
  standardmäßig weg (zum Beispiel Auth0 und Okta): Fügen Sie sie mit einem Claim-Mapper hinzu. Wird eine
  Domain oder ein Mandant aus der Liste entfernt, endet auch der API-Zugriff seiner Benutzer.
- Bearer-Anfragen sind zustandslos. Senden Sie das Token bei jeder Anfrage und **kein
  Sitzungs-Cookie**: Eine Anfrage mit beidem wird mit `400` abgelehnt.

## Die Keycloak-Anmeldeseite in Ihrer Marke

Wenn Sie sich über Keycloak anmelden, kann die Marke aus Administration › Branding auch auf der Anmeldeseite, in
der Kontoverwaltung (Account Console) und in den E-Mails von Keycloak erscheinen. Helix erstellt aus der veröffentlichten Marke ein
Keycloak-Theme als JAR (`GET /pentaho/api/helix/brand/keycloak-theme.jar`, Berechtigung „Manage Branding“). Sie legen
es in den Ordner `providers/` Ihres Keycloak und wählen `helix-brand` als Login-, Account- und E-Mail-Theme des Realms.
Helix sendet nichts an Keycloak.
Schritte, Grenzen und Aktualisierung: `docs/brand/keycloak-theme.md` im Plattform-Repository.

## Fehlerbehebung

Alle SSO-Meldungen stehen in `tomcat/logs/pentaho.log` unter `org.pentaho.platform.security.sso`.
Die Protokollzeilen sind englisch.

| Was Personen sehen | Wahrscheinliche Ursache | Im Protokoll suchen |
| --- | --- | --- |
| „Die Anmeldung über &lt;Anbieter&gt; ist gerade nicht verfügbar“ | Der Identitätsanbieter ist ausgefallen oder vom Server aus nicht erreichbar, oder die Aussteller-URI ist falsch. Helix prüft das Discovery-Dokument vor der Weiterleitung (2 Sekunden Zeitlimit). | `could not read the issuer at ...` |
| „Die Anmeldung per Single Sign-on war nicht möglich“ | Der Name ist reserviert, gehört zu einem nicht verknüpften lokalen Konto oder ist an ein anderes Konto beim Identitätsanbieter gebunden; oder der Namens-Claim fehlt. | `SSO sign-in through '<id>' refused: ...` |
| „Die Anmeldung per Single Sign-on war nicht möglich“ bei Google, Auth0 oder Entra | Die E-Mail-Adresse ist nicht bestätigt, oder die Domain bzw. der Mandant der Person steht nicht in `allowed-domains` / `allowed-tenants`. | `refused: ... not in sso.registration.<id>.allowed-...` oder `has not verified the email address` |
| „Die Anmeldung per Single Sign-on war nicht möglich“ bei neuen Personen aus Entra, wenn mehrere Mandanten zugelassen sind | Nichts legt fest, dass die Domain ihres Benutzernamens zu ihrem Mandanten gehört. | `refused: ... nothing gives it to tenant ...`: `tenant-domains` setzen |
| „Die Anmeldung per Single Sign-on war nicht möglich“ bei Entra nach einer Änderung von `scopes` | Ohne `profile` sendet Entra keine `oid`. | `the ID token has no tid or oid` oder `belongs to another account` |
| Bei Entra nur die Standardrolle | Der Gruppen-Claim ist nicht konfiguriert, oder die Person ist in mehr als 200 Gruppen. Mit eingeschaltetem `graph-groups` hat Microsoft Graph nicht geantwortet oder abgelehnt. | `Entra group overage`; mit `graph-groups`: `could not read the user's groups from Microsoft Graph` mit dem Grund. `403` bedeutet, dass die Berechtigung fehlt. |
| „Dieses Google-Konto kann hier nicht verwendet werden. Melden Sie sich mit Ihrem Firmenkonto an.“ | Es ist ein privates Google-Konto oder gehört zum Workspace einer anderen Firma. Wählt Google es immer wieder aus, muss sich die Person bei Google davon abmelden. | `refused: '...' is a personal Google account` oder `has an account of the Google Workspace '...'` |
| Administratoren aus Entra haben ihre Administratorrollen verloren | Mehrere Mandanten dürfen sich anmelden, und ihr Mandant steht nicht in `admin-tenants`. | `administrator roles [...] are not given`, und beim Start die Zeile, die zu ergänzen ist |
| Bei Google nur die Standardrolle | Google sendet keine Gruppen, und die Person hat keinen Eintrag in `user-roles`, oder er wird nicht verwendet. | `user-roles for this address are not given, because ...`, oder beim Start `user-roles names the role ...` |
| Anmeldung klappt, aber Planen oder Speichern nicht | Den zugeordneten Rollen fehlen diese Berechtigungen. | (siehe [Rollen und Berechtigungen](#rollen-und-berechtigungen)) |
| „Die Anmeldung per Single Sign-on war nicht möglich“ bei allen, direkt nach der Anmeldung beim Identitätsanbieter | Das Client-Geheimnis ist falsch. Wenn Sie es selbst verschlüsselt haben, prüfen Sie, ob ein Zeilenumbruch aus einer Datei mit verschlüsselt wurde. Speichern Sie es unter **Verwaltung > Single Sign-on** neu; dabei wird es bereinigt. | Nichts in `pentaho.log`; die Adresse endet auf `sso_error=refused`. Das Protokoll des Identitätsanbieters zeigt einen ungültigen Client (Keycloak: `invalid_client_credentials`). |
| „Die Anmeldung über &lt;Anbieter&gt; ist gerade nicht verfügbar“, und der Anbieter verwendet einen privaten Schlüssel | Die Schlüsseldatei lässt sich nicht lesen oder verwenden, oder ihr Zertifikat ist abgelaufen. | `client key of '<id>' (...) cannot be used: ...` |
| „Die Anmeldung per Single Sign-on war nicht möglich“ bei allen, nachdem der Schlüssel ersetzt wurde | Das neue Zertifikat ist beim Anbieter nicht registriert, oder dort steht nur noch das alte. | `client key of '<id>' (...): in use, certificate valid until ...` und das Protokoll des Anbieters |
| Der Identitätsanbieter zeigt einen Fehler zur Redirect-URI, und niemand kommt zu Helix zurück | Die verwendete Adresse ist beim Identitätsanbieter nicht registriert, einschließlich des Ports. | Nichts: Der Identitätsanbieter bricht die Anmeldung ab. Vergleichen Sie die `redirect_uri` in der Adresszeile des Browsers mit den registrierten. |
| Nach dem Neuanlegen des Realms werden alle abgelehnt | Ein neuer Realm gibt Benutzern neue Subjekte, ihre Namen sind aber noch an die alten gebunden. | `belongs to another account at the identity provider` |
| „Zu viele fehlgeschlagene Anmeldungen“ im Passwortformular | 10 fehlgeschlagene Passwort-Anmeldungen von einer Adresse innerhalb von 24 Stunden sperren die Formularanmeldung von dieser Adresse. | Ein Neustart des Servers hebt die Sperre auf. |
| Anmeldung schlägt direkt nach dem Identitätsanbieter fehl, mit „war nicht möglich“ | Die Uhren von Server und Identitätsanbieter weichen um mehr als eine Minute ab, daher wirken die Token abgelaufen oder noch nicht gültig. | Auf INFO-Ebene nichts: Prüfen Sie beide Uhren (NTP). Bearer-Aufrufe protokollieren `The bearer token is not valid`. |
| Werkzeuge erhalten `401` mit einem Token | Das Token ist falsch, abgelaufen, widerrufen oder gehört jemand anderem, oder die Adresse ist gedrosselt. | `Access token sign-in refused for '<user>' from <address>: ...` |

Bei einem neu angelegten Realm: Entfernen Sie die betroffenen Benutzer unter **Verwaltung > Benutzer >
Single-Sign-on-Benutzer**. Ihre Namen werden freigegeben, und ihre nächste Anmeldung bindet das neue
Konto.

Der Notfallzugang ist immer `https://<server>/pentaho/Login?local=1`.

## Sicherheitshinweise

- **Was Helix speichert:**
  - SSO-Benutzer (Name, Rollen, Identitätsanbieter, Subjekt, Mandanten- und Objekt-ID bei Entra,
    E-Mail-Adresse, letzte Anmeldung) unter `/etc/helix-sso/users`;
  - Hashes der Zugriffstoken, nie die Token selbst, unter `/etc/helix-sso/tokens`.

  Beides ist verborgen und nur für Administratoren zugänglich.
- **Nicht gespeichert:** Zugriffs- und Aktualisierungstoken des Identitätsanbieters werden nicht
  aufbewahrt. Das ID-Token liegt nur für die Abmeldung in der HTTP-Sitzung. Mit eingeschaltetem
  `graph-groups` wird das Zugriffstoken während der Anmeldung nur gegenüber Microsoft Graph verwendet und
  danach verworfen.
- **Cluster:** Der Anmeldestatus liegt in der HTTP-Sitzung; verwenden Sie daher Sticky Sessions, wie es
  Clustering ohnehin erfordert. Server mit gemeinsamem Repository sehen die SSO-Benutzer der anderen
  innerhalb von 5 Minuten, neue oder widerrufene Token innerhalb einer Minute.
- **Session Fixation:** Die Sitzungs-ID ändert sich bei jeder SSO-Anmeldung.
- **Private Schlüssel:** Helix liest eine Schlüsseldatei nur dort, wohin die Einstellungen zeigen, und hält
  den Schlüssel im Speicher. Die Einstellungs-API meldet nur, dass ein Schlüssel verwendet wird, nie Pfad,
  Passwort oder Zertifikat. Weder der Schlüssel noch sein Passwort oder eine signierte Erklärung wird
  protokolliert.
- **Die Einstellungsdatei:** Wenn die Konsole `sso.properties` speichert, ist die Datei danach nur noch
  für das Konto des Servers lesbar und schreibbar. Ein in der Konsole eingegebenes Client-Geheimnis wird
  als `ENC:…` gespeichert, verschlüsselt mit dem Passwortdienst der Plattform, wie bei
  `tray.properties`. Das hält es aus Sicherungen und Bildschirmfotos heraus. Gegen jemanden, der die
  Dateien des Servers lesen kann, ist es kein starker Schutz; verwenden Sie daher besser eine
  Umgebungsvariable. Von Hand geschriebene `ENC:`-Werte funktionieren auch; Sie erhalten einen von
  `/pentaho/api/password/encrypt`. Geheimnisse erscheinen nie in den Antworten der Einstellungs-API oder
  in den Protokollen. Jedes Speichern wird mit dem Namen des Administrators protokolliert.
- **Einstellungen ändern:** Speichern und Testen (PUT und POST unter `/plugin/helix-sso/api/settings`)
  erfordern die Berechtigung „Sicherheit verwalten“. Sie sind CSRF-geschützt, wenn das
  Helix-Security-Web-Plugin CSRF erzwingt, und werden abgelehnt, wenn ein Browser die Anfrage als von
  einer anderen Website stammend kennzeichnet. „Verbindung testen“ meldet nur Prüfergebnisse und folgt
  Weiterleitungen nur auf demselben Server.
- **Das Notfallkonto:** Halten Sie es lokal, tragen Sie es in `sso.reserved-user-names` ein und bewahren
  Sie sein Passwort sicher auf.
