/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.engine.security.userroledao;

/**
 * Hears about changes to a user's account after they are saved (CWBA-836): a plugin that keeps something tied to a
 * person, such as a grant the person approved, can take it back when someone else changes that person's account.
 *
 * <p>Publish an implementation with {@code PentahoSystem} (for example {@code <pen:publish as-type=...>} in a plugin's
 * Spring file). The platform calls every published listener:</p>
 * <ul>
 *   <li>after the change is committed: a listener never sees a change that was rolled back;</li>
 *   <li>on the thread that made the change, so a listener must be quick and must not call back into the user and role
 *   store;</li>
 *   <li>for every way of changing accounts: the REST services, the SOAP service, user import, and code that uses the
 *   published {@link IUserRoleDao};</li>
 *   <li>never to block or undo the change: a listener that throws is logged at WARN (the user and the kind of change,
 *   never a password) and the next listener is called.</li>
 * </ul>
 */
public interface IUserAccountListener {

  /** What changed. */
  enum Change {
    /** The user's password was set. */
    PASSWORD_SET,
    /** The user's roles changed: roles given or taken, or the user added to or removed from a role. */
    ROLES_CHANGED,
    /** The user was removed. */
    REMOVED,
    /** A user was created under this name: a new account, even when an earlier one had the same name. */
    CREATED,
    /**
     * The user's single sign-on account was removed, so the name can next sign in through another identity provider
     * account.
     */
    SSO_LINK
  }

  /**
   * One change: whose account, what changed, and who changed it. {@code actor} is the signed-in user who made the
   * change, or null when it was made by the platform itself with no user behind it (an import or start-up script);
   * such a change counts as an administrator's.
   */
  final class AccountChange {
    private final String user;
    private final Change change;
    private final String actor;
    private final long number;

    public AccountChange( String user, Change change, String actor ) {
      this( user, change, actor, 0 );
    }

    /** @param number this change's place in the platform's count of account changes; 0 when not counted */
    public AccountChange( String user, Change change, String actor, long number ) {
      if ( user == null || change == null ) {
        throw new IllegalArgumentException( "user and change are needed" );
      }
      this.user = user;
      this.change = change;
      this.actor = actor;
      this.number = number;
    }

    /**
     * This change's number in the platform's count of account changes (it is already saved when you hear about it), or
     * 0 when it wasn't counted. Keep the highest number you have heard, to tell later whether you missed changes: see
     * {@code UserAccountChanges.count()} in the platform core.
     */
    public long getNumber() {
      return number;
    }

    public String getUser() {
      return user;
    }

    public Change getChange() {
      return change;
    }

    /** Who made the change; null for the platform itself. */
    public String getActor() {
      return actor;
    }

    /** Whether the user changed their own account; false when someone else or the platform did. */
    public boolean isOwn() {
      return actor != null && actor.equals( user );
    }

    @Override
    public String toString() {
      return change + " for " + user + ( isOwn() ? " by the user" : actor == null ? " by the platform" : " by " + actor );
    }
  }

  /** Called once for each change, after it is saved. Must not throw; if it does, the change stands. */
  void accountChanged( AccountChange change );
}
