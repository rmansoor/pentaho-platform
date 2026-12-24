/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.security.sso;

import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.SystemSessions;

import java.util.List;
import java.util.concurrent.Callable;

/**
 * Exposes the {@link FederatedUserStore} to the platform. Published with
 * {@code helix.user-source=true}, so the platform's user-source slot adds it after the configured
 * provider and the JCR system provider: schedules run as SSO users get their roles, and SSO users
 * appear in user and role pickers.
 */
public class FederatedUserRoleListService implements IUserRoleListService {

  private static final ThreadLocal<Boolean> LEFT_OUT = new ThreadLocal<>();

  private final FederatedUserStore store;

  public FederatedUserRoleListService( FederatedUserStore store ) {
    this.store = store;
  }

  /** Runs the question with this service answering "no roles", to learn what the rest of the platform knows. */
  static <T> T without( Callable<T> question ) throws Exception {
    LEFT_OUT.set( Boolean.TRUE );
    try {
      return question.call();
    } finally {
      LEFT_OUT.remove();
    }
  }

  @Override public List<String> getAllRoles() {
    return LEFT_OUT.get() != null ? List.of() : store.allRoles();
  }

  @Override public List<String> getSystemRoles() {
    return List.of();
  }

  @Override public List<String> getAllRoles( ITenant tenant ) {
    return store.allRoles();
  }

  @Override public List<String> getAllUsers() {
    return store.allUsers();
  }

  @Override public List<String> getAllUsers( ITenant tenant ) {
    return store.allUsers();
  }

  @Override public List<String> getUsersInRole( ITenant tenant, String role ) {
    return store.usersInRole( role );
  }

  /**
   * The roles of a federated user. The platform's own system identity is never a federated user: when
   * {@code runAsSystem} makes it, the answer is empty without asking the store, whose first read itself runs as the
   * system and would ask again.
   */
  @Override public List<String> getRolesForUser( ITenant tenant, String username ) {
    if ( isSystemIdentity( username ) ) {
      return List.of();
    }
    return store.rolesFor( username );
  }

  /** Whether the name is that of the platform's system session on this thread. */
  static boolean isSystemIdentity( String username ) {
    IPentahoSession session = PentahoSessionHolder.getSession();
    return username != null && SystemSessions.isSystem( session ) && username.equals( session.getName() );
  }
}
