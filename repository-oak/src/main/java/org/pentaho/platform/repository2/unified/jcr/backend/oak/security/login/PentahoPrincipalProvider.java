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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login;

import java.security.Principal;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;

import org.apache.jackrabbit.oak.spi.security.principal.EveryonePrincipal;
import org.apache.jackrabbit.oak.spi.security.principal.PrincipalProvider;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoAcl;

/**
 * Oak principals for Pentaho's users and roles, from a {@link PentahoPrincipalSource} (the Oak counterpart of
 * SpringSecurityPrincipalProvider): a user's principals are the user, its roles and {@code everyone}; the configured
 * admin id is the repository admin. ACL metadata entries resolve to Pentaho's AclMetadataPrincipal, as on Jackrabbit
 * 2, but never log in.
 * <p>
 * Principal search is not supported: Pentaho lists users and roles through its own services, not the repository.
 */
public final class PentahoPrincipalProvider implements PrincipalProvider {

  private final PentahoPrincipalSource source;

  private final String adminId;

  public PentahoPrincipalProvider( PentahoPrincipalSource source, String adminId ) {
    this.source = source;
    this.adminId = adminId;
  }

  public String getAdminId() {
    return adminId;
  }

  @Override
  public Principal getPrincipal( String name ) {
    if ( name == null ) {
      return null;
    }
    if ( PentahoAcl.isMetadataPrincipal( name ) ) {
      // Pentaho reads its ACL metadata from this class (JcrAclMetadataStrategy), as Jackrabbit 2's providers gave it
      return new org.pentaho.platform.repository2.unified.jcr.JcrAclMetadataStrategy.AclMetadataPrincipal( name );
    }
    if ( name.equals( adminId ) ) {
      return new PentahoPrincipals.Admin( name );
    }
    switch ( source.kind( name ) ) {
      case USER:
        return new PentahoPrincipals.User( name );
      case ROLE:
        return new PentahoPrincipals.Role( name );
      default:
        return null;
    }
  }

  @Override
  public Set<Principal> getMembershipPrincipals( Principal principal ) {
    if ( !( principal instanceof PentahoPrincipals.User ) ) {
      return Collections.emptySet();
    }
    Set<Principal> groups = new LinkedHashSet<>();
    for ( String role : source.roles( principal.getName() ) ) {
      groups.add( new PentahoPrincipals.Role( role ) );
    }
    groups.add( EveryonePrincipal.getInstance() );
    return groups;
  }

  /** The principals a session for this user gets: the user, its roles and everyone; none if the user is unknown. */
  @Override
  public Set<? extends Principal> getPrincipals( String userId ) {
    Principal p = getPrincipal( userId );
    if ( p instanceof PentahoPrincipals.Admin ) {
      return Collections.singleton( p );
    }
    if ( !( p instanceof PentahoPrincipals.User ) ) {
      return Collections.emptySet();
    }
    Set<Principal> all = new LinkedHashSet<>();
    all.add( p );
    all.addAll( getMembershipPrincipals( p ) );
    return all;
  }

  @Override
  public Iterator<? extends Principal> findPrincipals( String nameHint, int searchType ) {
    return Collections.emptyIterator();
  }

  @Override
  public Iterator<? extends Principal> findPrincipals( int searchType ) {
    return Collections.emptyIterator();
  }
}
