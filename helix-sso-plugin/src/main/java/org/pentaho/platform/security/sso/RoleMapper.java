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

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Maps the identity provider's groups to Pentaho roles, always adding the default role. */
public class RoleMapper {

  private final Map<String, List<String>> roleMap;
  private final String defaultRole;

  public RoleMapper( Map<String, List<String>> roleMap, String defaultRole ) {
    this.roleMap = roleMap;
    this.defaultRole = defaultRole;
  }

  public Set<String> map( Collection<String> groups ) {
    Set<String> roles = new LinkedHashSet<>();
    if ( groups != null ) {
      for ( String group : groups ) {
        // Keycloak sends "/helix-admins" when full group paths are on; match either form.
        String bare = group.startsWith( "/" ) ? group.substring( group.lastIndexOf( '/' ) + 1 ) : group;
        List<String> mapped = roleMap.getOrDefault( group, roleMap.get( bare ) );
        if ( mapped != null ) {
          roles.addAll( mapped );
        }
      }
    }
    if ( defaultRole != null ) {
      roles.add( defaultRole );
    }
    return roles;
  }
}
