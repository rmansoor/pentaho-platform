# Plugin developer guide: hearing about account changes

A plugin that keeps something tied to a person, such as a grant the person approved, may need to take it back when someone else changes that person's account. The platform tells plugins about such changes through one interface in the public API (CWBA-836):

`org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener`

## What you hear

`accountChanged(AccountChange change)` is called once for each change, after it is saved. The change carries:

| | |
|---|---|
| `getUser()` | whose account changed |
| `getChange()` | what changed (below) |
| `getActor()` | the signed-in user who made the change; `null` when the platform made it with no user behind it (an import, a start-up script) |
| `isOwn()` | true only when the user changed their own account |

A change with no actor counts as an administrator's change, not the user's own.

| Change | When |
|---|---|
| `PASSWORD_SET` | the user's password was set: by the user, by an administrator, or by an import that overwrites users |
| `ROLES_CHANGED` | roles given to or taken from the user, the user added to or removed from a role, or a role the user was in deleted |
| `REMOVED` | the user was removed |
| `CREATED` | a user was created under this name: a new account, even when an earlier one had the same name |
| `SSO_LINK` | an administrator removed the user's single sign-on account, so the name can next sign in through another identity provider account |

There is no enable/disable change: repository users have no such operation. Locks after failed sign-ins come and go in the sign-in layer and need no event, because unlocking gives no one new access to the account.

## Where it fires from

Every way of changing accounts goes through it:
- the user and role REST services;
- the SOAP user and role service;
- user import (restore, and the import's "overwrite" of existing users);
- any code that uses the published `IUserRoleDao`, including the internal `userRoleDaoTxn`;
- the SSO plugin's "remove SSO user".

The store's changes are seen by an interceptor that wraps both published store proxies outside their transaction interceptor (`userAccountChangeInterceptor` in `repository.spring.xml`). It therefore runs after the transaction commits, and a change that fails or rolls back fires nothing.

## Rules for a listener

- **Be quick.** You are called on the thread that made the change, inside the administrator's request. Record what you need and return.
- **Don't call back into the user and role store** from the listener.
- **Throwing changes nothing.** The change stands, the next listener is still called, and the platform logs a WARN with the listener's class, the user and the kind of change. No password or other secret is ever passed to you or logged.
- **You only hear changes while you are running.** See "Missed changes" below.

## Missed changes

Plugin changes (remove, turn off, roll back) apply only at a server start, so a plugin can miss account changes made during server runs when it was removed or turned off. To tell, the platform counts every account change and saves the count before anyone hears about it:

- `AccountChange.getNumber()` is the change's number in that count.
- `org.pentaho.platform.engine.security.UserAccountChanges.count()` is the count now: empty when the server has never counted a change, and an `IOException` when the count can't be read.

The count is saved whole (a temporary file renamed over the old one) in the solution's `system/.helix-account-changes`, and it never goes down.

What a plugin does:
1. Save the highest number you have heard, next to your own data, every time you hear a change.
2. On start, compare it with `count()`:
   - **Equal:** you missed nothing.
   - **The count is higher:** changes were made while you weren't running.
   - **The count is lower, or can't be read:** the server or your data was restored or rolled back.
   - **Neither exists:** a first-ever start, with nothing to re-check.
3. In every case but "equal" and "first-ever start", treat everything you hold for people as possibly stale (fail closed). Then save the count as your number.

The count is global, not per user, so any account change during a gap makes a plugin re-check everything it holds, not only what belongs to the changed users. Gaps are rare and re-checking is cheap; a per-user record would need the platform to keep a history of changes, which it doesn't.

## Publishing one

Publish an implementation with `PentahoSystem`, for example in the plugin's Spring file:

```xml
<bean id="myAccountListener" class="com.example.MyAccountListener">
  <pen:publish as-type="org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener"/>
</bean>
```

or in code, kept until the plugin stops:

```java
IPentahoObjectRegistration reg = PentahoSystem.registerObject( listener, IUserAccountListener.class );
// on stop:
reg.remove();
```

## Example

```java
public class GrantGuard implements IUserAccountListener {
  @Override
  public void accountChanged( AccountChange c ) {
    if ( c.isOwn() ) {
      return; // the person's own change
    }
    switch ( c.getChange() ) {
      case REMOVED:
      case CREATED:
        grants.endAllOf( c.getUser(), "a different account" );
        break;
      default:
        grants.backToRequested( c.getUser(), "account changed by an administrator" );
    }
  }
}
```
