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
- **You only hear changes while you are installed.** If your plugin can be removed and installed again, check on start whether you might have missed changes, and treat that case safely. For example, the dashboards plugin drops every person grant back to "requested" when it starts and finds grants without its own run marker.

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
