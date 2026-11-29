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

import java.security.Principal;
import java.util.LinkedHashSet;
import java.util.Set;

import org.apache.jackrabbit.api.security.principal.GroupPrincipal;
import org.apache.jackrabbit.oak.api.Root;
import org.apache.jackrabbit.oak.namepath.NamePathMapper;
import org.apache.jackrabbit.oak.security.authorization.AuthorizationConfigurationImpl;
import org.apache.jackrabbit.oak.spi.security.authorization.permission.PermissionProvider;
import org.apache.jackrabbit.oak.spi.security.principal.AdminPrincipal;
import org.apache.jackrabbit.oak.spi.security.principal.EveryonePrincipal;
import org.apache.jackrabbit.oak.spi.security.principal.PrincipalConfiguration;
import org.apache.jackrabbit.oak.spi.security.principal.SystemPrincipal;
import org.apache.jackrabbit.oak.spi.security.principal.SystemUserPrincipal;

/**
 * Oak's authorization with Pentaho's access decisions (CWBA-120). ACLs are stored and managed by Oak's default access
 * control manager, in the same {@code rep:policy} form Jackrabbit 2 used (so migrated ACLs work unchanged); only the
 * decisions change: a {@link PentahoPermissionProvider} replaces Oak's for every session except admin and system
 * sessions, which keep Oak's (full access), as Jackrabbit 2's admin did.
 * <p>
 * Install it with the {@code importBehavior=besteffort} parameter: Pentaho's metadata entry uses a principal name no
 * principal has, which Oak otherwise refuses.
 */
public class PentahoAuthorizationConfiguration extends AuthorizationConfigurationImpl {

  private volatile PentahoSessionSupport sessionSupport = PentahoSessionSupport.NONE;

  /**
   * @param sessionSupport magic ACEs and owner names for a session; {@link PentahoSessionSupport#NONE} by default
   */
  public void setSessionSupport( PentahoSessionSupport sessionSupport ) {
    this.sessionSupport = sessionSupport == null ? PentahoSessionSupport.NONE : sessionSupport;
  }

  @Override
  public PermissionProvider getPermissionProvider( Root root, String workspaceName, Set<Principal> principals ) {
    if ( isAdministrative( principals ) ) {
      return super.getPermissionProvider( root, workspaceName, principals );
    }
    String user = null;
    Set<String> groups = new LinkedHashSet<>();
    for ( Principal p : principals ) {
      if ( p instanceof GroupPrincipal || p instanceof EveryonePrincipal ) {
        groups.add( p.getName() );
      } else if ( user == null ) {
        user = p.getName();
      } else {
        groups.add( p.getName() );
      }
    }
    PrincipalConfiguration principalConfig = getSecurityProvider().getConfiguration( PrincipalConfiguration.class );
    PentahoPermissionProvider provider = new PentahoPermissionProvider( root, getRootProvider(), getContext(),
      principalConfig.getPrincipalProvider( root, NamePathMapper.DEFAULT ), sessionSupport,
      user == null ? "" : user, groups );
    provider.setWorkspaceName( workspaceName );
    return provider;
  }

  static boolean isAdministrative( Set<Principal> principals ) {
    for ( Principal p : principals ) {
      if ( p instanceof AdminPrincipal || p instanceof SystemPrincipal || p instanceof SystemUserPrincipal ) {
        return true;
      }
    }
    return false;
  }
}
