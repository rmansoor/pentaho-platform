/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified.jcr.backend.oak.platform;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;

import javax.jcr.Session;

import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.security.policy.rolebased.AbstractJcrBackedRoleBindingDao;

/**
 * Logical roles from Pentaho's role binding DAO, read with a repository admin session: the admin keeps Oak's own
 * permission provider, so the lookup cannot need Pentaho's session support again (the DAO's convenience methods would
 * use the user's own session, which is still being set up).
 */
public class RoleBindingLogicalRoleResolver implements PlatformSessionSupport.LogicalRoleResolver {

  private final AbstractJcrBackedRoleBindingDao roleBindings;

  private final Callable<Session> adminSessions;

  /**
   * @param roleBindings  the role binding DAO (roleAuthorizationPolicyRoleBindingDaoTarget)
   * @param adminSessions opens a repository admin session (OakRepositoryBackend#loginAsAdmin)
   */
  public RoleBindingLogicalRoleResolver( AbstractJcrBackedRoleBindingDao roleBindings,
                                         Callable<Session> adminSessions ) {
    this.roleBindings = roleBindings;
    this.adminSessions = adminSessions;
  }

  @Override
  public Set<String> boundLogicalRoles( ITenant tenant, List<String> runtimeRoles ) {
    if ( runtimeRoles.isEmpty() ) {
      return Collections.emptySet();
    }
    Session admin = null;
    try {
      admin = adminSessions.call();
      return new LinkedHashSet<>( roleBindings.getBoundLogicalRoleNames( admin, tenant, runtimeRoles ) );
    } catch ( Exception e ) {
      // fail closed: no logical roles, so no magic ACEs
      return Collections.emptySet();
    } finally {
      if ( admin != null ) {
        admin.logout();
      }
    }
  }
}
