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
import java.util.function.Function;
import java.util.function.Supplier;

/** Maps the identity provider's groups to Pentaho roles, always adding the default role. */
public class RoleMapper {

  /** The map for a provider id (null: the global map). */
  private final Function<String, Map<String, List<String>>> roleMap;
  private final Supplier<String> defaultRole;

  /** Follows the settings: a role map saved from the console applies to the next sign-in. */
  public RoleMapper( SsoSettings settings ) {
    this.roleMap = settings::roleMapFor;
    this.defaultRole = settings::defaultRole;
  }

  public RoleMapper( Map<String, List<String>> roleMap, String defaultRole ) {
    this.roleMap = id -> roleMap;
    this.defaultRole = () -> defaultRole;
  }

  /** The global map: for callers that don't know the provider. */
  public Set<String> map( Collection<String> groups ) {
    return map( null, groups );
  }

  /** The roles for groups sent by this provider: its own map when it has one, else the global map. */
  public Set<String> map( String registrationId, Collection<String> groups ) {
    return mapBy( this.roleMap.apply( registrationId ), groups );
  }

  /** The roles for groups by this map. */
  Set<String> mapBy( Map<String, List<String>> roleMap, Collection<String> groups ) {
    String defaultRole = this.defaultRole.get();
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
