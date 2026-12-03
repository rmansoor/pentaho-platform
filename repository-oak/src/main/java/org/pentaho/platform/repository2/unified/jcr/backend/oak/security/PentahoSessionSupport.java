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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security;

import java.util.Set;

/**
 * What the access decisions need from the Pentaho platform about a session, beyond its principals: the magic ACEs
 * (from the user's runtime roles and their logical-role bindings) and the tenant that qualifies owner names. The
 * Spring Security login bridge (CWBA-121) provides the real one; {@link #NONE} has no magic ACEs and leaves owner
 * names as stored.
 */
public interface PentahoSessionSupport {

  PentahoSessionSupport NONE = new PentahoSessionSupport() {
    @Override
    public PentahoAccessEvaluator.MagicAceSource magicAces( String userPrincipal, Set<String> groups ) {
      return PentahoAccessEvaluator.MagicAceSource.NONE;
    }

    @Override
    public String ownerPrincipal( String owner, String userPrincipal ) {
      return owner;
    }
  };

  /** The magic ACEs for a session with this user and these groups. */
  PentahoAccessEvaluator.MagicAceSource magicAces( String userPrincipal, Set<String> groups );

  /** The principal name a stored owner name stands for in this user's session (JcrTenantUtils.getTenantedUser). */
  String ownerPrincipal( String owner, String userPrincipal );

  /**
   * The root folder of this user's tenant (ServerRepositoryPaths#getTenantRootFolderPath), or null for no tenant.
   * Jackrabbit 2 let a node's own entries count as rights on its parent only for nodes below it
   * (PentahoCompiledPermissionsImpl#isBelowRootFolder): so a tenant admin cannot remove the tenant's root folder.
   * Null (the default) does not limit that rule.
   */
  default String tenantRootFolder( String userPrincipal ) {
    return null;
  }
}
