# Signing in to Helix with single sign-on

*[Deutsch](user-guide.de.md)*

Your organisation signs you in to Helix through its own sign-in service (the *identity provider*),
the same one you use for other work applications.

- [Sign in](#sign-in)
- [Sign out](#sign-out)
- [When sign-in doesn't work](#when-sign-in-doesnt-work)
- [Access tokens for desktop and command-line tools](#access-tokens-for-desktop-and-command-line-tools)

## Sign in

1. Open Helix, for example `https://bi.example.com/pentaho`.
2. Choose **Sign in with &lt;your organisation&gt;**.
3. Sign in at your organisation's page as usual. If you're already signed in there, this step is
   skipped.
4. You're back in Helix, on the page you were opening, or on Home.

![The Helix sign-in page](../../helix-fork/login-page/after/sso-light-en-1280.png)

What you can do in Helix comes from your groups at your organisation. If something is missing, ask
your administrator to check your groups; changes apply the next time you sign in.

**If your session ends** while you're working, Helix asks you to sign in again in a small window. Choose
**Sign in with &lt;your organisation&gt;** there, and you carry on where you were.

**Use a password instead** is for local Helix accounts only, such as an administrator's. Your
organisation account's password doesn't work there.

## Sign out

Use **Sign out** in the console's user menu (bottom of the left-hand bar). This signs you out of
Helix and of your organisation's sign-in service, so the next person at the computer has to sign in
again.

## When sign-in doesn't work

| What you see | What to do |
| --- | --- |
| "Sign-in through &lt;provider&gt; is not available right now" | Your organisation's sign-in service can't be reached. Try again in a few minutes. |
| "Single sign-on could not sign you in" | Helix refused this account, for example because your user name belongs to another Helix account. Ask your administrator, and tell them the time you tried. |
| "This Google account cannot be used here" | You used a personal Google account. Choose **Sign in** again and pick your company account. If Google doesn't let you choose, sign out of the personal one at Google first. |
| You sign in but can't see or do something | Your groups don't give you that permission in Helix. Ask your administrator. |

## Access tokens for desktop and command-line tools

Spoon, Kitchen, Pan, Report Designer and the import/export command-line tools can't open your
organisation's sign-in page. Instead, they sign in with your **Helix user name** and an **access
token** as the password.

### Make a token

1. In the Helix console, open your user menu (your name at the bottom of the left-hand bar) and
   choose **Access tokens**.
2. Give the token a name that says where it's used, such as "Spoon on my laptop", choose how long
   it lasts, and choose **Make token**.
3. **Copy the token now.** Helix shows it only once. If you lose it, revoke it and make another.

   ![A new access token, shown once](images/access-tokens-new.png)

Make a separate token for each tool and computer, so you can revoke one without affecting the
others. Keep tokens as safe as a password: anyone with your user name and a token can use Helix as
you.

### Use a token

Wherever the tool asks for your Helix password, enter the token. Your user name is your Helix user
name, as shown at the bottom of the console's left-hand bar.

- **Spoon:** **Connect** (top right) > **Pentaho Repository**, with the repository URL
  `https://<server>/pentaho`. Sign in with your user name, and the token as the password.
- **Kitchen and Pan:** `-rep=<repository name> -user=<your user name> -pass=<token>`. The
  repository name is the one you gave the connection in Spoon on that computer.
- **Report Designer:** **File > Publish**, with the server URL `https://<server>/pentaho`, your user
  name, and the token as the password.
- **Import and export** (`import-export.sh` / `.bat`): `--url=https://<server>/pentaho
  --username=<your user name> --password=<token>`.

In scripts, read the token from a protected file or environment variable rather than writing it into
the script.

### Expiry and revoking

The **Access tokens** dialog lists your tokens with their expiry and when each was last used.

- **Revoke** stops a token at once, for example when a laptop is lost or a script is retired.
- When a token expires, the tool's sign-in fails. Make a new token and update the tool.
- Your administrator can also revoke your tokens. Removing your Helix account revokes all of them.

A token can only be used by tools: it doesn't work on the sign-in page, and it can't make more
tokens.
