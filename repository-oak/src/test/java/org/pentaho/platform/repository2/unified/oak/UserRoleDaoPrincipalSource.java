/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.oak;

import java.util.LinkedHashSet;
import java.util.Set;

import org.pentaho.platform.api.engine.security.userroledao.IPentahoRole;
import org.pentaho.platform.api.engine.security.userroledao.IUserRoleDao;
import org.pentaho.platform.api.mt.ITenantedPrincipleNameResolver;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoPrincipalSource;

/**
 * Users and roles from the test context's user role DAO, as TestPrincipalProvider finds them for the Jackrabbit 2 ITs:
 * the Oak counterpart, for running the repository's IT harness on Oak.
 */
public class UserRoleDaoPrincipalSource implements PentahoPrincipalSource {

  private final IUserRoleDao userRoleDao;

  private final ITenantedPrincipleNameResolver roleNames;

  public UserRoleDaoPrincipalSource( IUserRoleDao userRoleDao, ITenantedPrincipleNameResolver roleNames ) {
    this.userRoleDao = userRoleDao;
    this.roleNames = roleNames;
  }

  @Override
  public Kind kind( String name ) {
    try {
      if ( userRoleDao.getUser( null, name ) != null ) {
        return Kind.USER;
      }
      if ( userRoleDao.getRole( null, name ) != null ) {
        return Kind.ROLE;
      }
    } catch ( RuntimeException e ) {
      // unknown
    }
    return Kind.UNKNOWN;
  }

  @Override
  public Set<String> roles( String userName ) {
    Set<String> roles = new LinkedHashSet<>();
    for ( IPentahoRole role : userRoleDao.getUserRoles( null, userName ) ) {
      roles.add( roleNames.getPrincipleId( role.getTenant(), role.getName() ) );
    }
    return roles;
  }
}
