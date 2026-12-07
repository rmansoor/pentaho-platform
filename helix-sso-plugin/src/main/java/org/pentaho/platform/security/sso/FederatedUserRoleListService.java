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

import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.mt.ITenant;

import java.util.List;

/**
 * Exposes the {@link FederatedUserStore} to the platform. Published with
 * {@code helix.user-source=true}, so the platform's user-source slot adds it after the configured
 * provider and the JCR system provider: schedules run as SSO users get their roles, and SSO users
 * appear in user and role pickers.
 */
public class FederatedUserRoleListService implements IUserRoleListService {

  private final FederatedUserStore store;

  public FederatedUserRoleListService( FederatedUserStore store ) {
    this.store = store;
  }

  @Override public List<String> getAllRoles() {
    return store.allRoles();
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

  @Override public List<String> getRolesForUser( ITenant tenant, String username ) {
    return store.rolesFor( username );
  }
}
