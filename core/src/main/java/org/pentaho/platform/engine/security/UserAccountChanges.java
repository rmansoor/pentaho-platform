/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.engine.security;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.AccountChange;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.Change;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.SystemSessions;

import java.util.List;

/**
 * Tells the published {@link IUserAccountListener}s about a change to a user's account (CWBA-836). Called after the
 * change is saved: by the user and role store's proxy for passwords, roles and users, and by the single sign-on plugin
 * when an administrator removes an SSO user. Nothing here can block or undo the change.
 */
public final class UserAccountChanges {
  private static final Log LOG = LogFactory.getLog( UserAccountChanges.class );

  private UserAccountChanges() {
  }

  /** A change to {@code user}'s account, made by whoever is acting on this thread now. */
  public static void changed( String user, Change change ) {
    if ( user == null || user.isEmpty() ) {
      return;
    }
    fire( new AccountChange( user, change, SystemSessions.actor( PentahoSessionHolder.getSession() ) ) );
  }

  /** Calls every published listener; one that fails is logged and the rest still hear about it. */
  public static void fire( AccountChange change ) {
    List<IUserAccountListener> listeners;
    try {
      listeners = PentahoSystem.getAll( IUserAccountListener.class, null );
    } catch ( RuntimeException e ) {
      LOG.warn( "Account changes can't be passed on (" + change.getChange() + " for " + change.getUser() + "): "
        + e.getClass().getSimpleName() );
      return;
    }
    if ( listeners == null ) {
      return;
    }
    for ( IUserAccountListener l : listeners ) {
      try {
        l.accountChanged( change );
      } catch ( RuntimeException | LinkageError e ) {
        LOG.warn( "An account-change listener (" + l.getClass().getName() + ") failed for user " + change.getUser()
          + ", change " + change.getChange() + ": " + e.getClass().getSimpleName() + ". The change stands." );
      }
    }
  }
}
