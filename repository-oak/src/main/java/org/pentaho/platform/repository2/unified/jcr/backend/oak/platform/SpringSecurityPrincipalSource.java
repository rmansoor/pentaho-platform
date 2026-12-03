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

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.mt.ITenantedPrincipleNameResolver;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoPrincipalSource;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

/**
 * Pentaho's users and roles from Spring Security (CWBA-121), as SpringSecurityPrincipalProvider found them on
 * Jackrabbit 2:
 * <ul>
 * <li>a tenant-qualified user name is a user if the {@link UserDetailsService} knows it (or user verification is
 * skipped, security.properties' skipUserVerification); a tenant-qualified role name is a role;</li>
 * <li>a user's roles are the current Spring Security authentication's authorities if it is that user, otherwise
 * {@link IUserRoleListService#getRolesForUser}; either way tenant-qualified with the user's tenant.</li>
 * </ul>
 * Differs on purpose: Jackrabbit 2, when asked about another user while someone was logged in, returned the
 * logged-in user's authorities; this returns the asked user's roles. The special name {@code administrators} is
 * never a user, as before.
 */
public class SpringSecurityPrincipalSource implements PentahoPrincipalSource {

  private UserDetailsService userDetailsService;

  private IUserRoleListService userRoleListService;

  private final ITenantedPrincipleNameResolver userNames;

  private final ITenantedPrincipleNameResolver roleNames;

  private final boolean skipUserVerification;

  public SpringSecurityPrincipalSource( UserDetailsService userDetailsService, IUserRoleListService userRoleListService,
                                        ITenantedPrincipleNameResolver userNames,
                                        ITenantedPrincipleNameResolver roleNames, boolean skipUserVerification ) {
    this.userDetailsService = userDetailsService;
    this.userRoleListService = userRoleListService;
    this.userNames = userNames;
    this.roleNames = roleNames;
    this.skipUserVerification = skipUserVerification;
  }

  /**
   * For Spring on a server: the Spring Security services are looked up in PentahoSystem when first needed (they depend
   * on the repository, which depends on this), as SpringSecurityPrincipalProvider did.
   */
  public SpringSecurityPrincipalSource( ITenantedPrincipleNameResolver userNames,
                                        ITenantedPrincipleNameResolver roleNames, boolean skipUserVerification ) {
    this( null, null, userNames, roleNames, skipUserVerification );
  }

  private UserDetailsService userDetailsService() {
    if ( userDetailsService == null && org.pentaho.platform.engine.core.system.PentahoSystem.getInitializedOK() ) {
      userDetailsService = org.pentaho.platform.engine.core.system.PentahoSystem.get( UserDetailsService.class );
    }
    return userDetailsService;
  }

  private IUserRoleListService userRoleListService() {
    if ( userRoleListService == null && org.pentaho.platform.engine.core.system.PentahoSystem.getInitializedOK() ) {
      userRoleListService = org.pentaho.platform.engine.core.system.PentahoSystem.get( IUserRoleListService.class );
    }
    return userRoleListService;
  }

  @Override
  public Kind kind( String name ) {
    if ( name == null || "administrators".equals( name ) ) {
      return Kind.UNKNOWN;
    }
    if ( userNames.isValid( name ) ) {
      return skipUserVerification || userDetails( name ) != null ? Kind.USER : Kind.UNKNOWN;
    }
    if ( roleNames.isValid( name ) ) {
      return Kind.ROLE;
    }
    return Kind.UNKNOWN;
  }

  @Override
  public Set<String> roles( String userName ) {
    ITenant tenant = userNames.getTenant( userName );
    Collection<String> roles;
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if ( auth != null && auth.getAuthorities() != null && !auth.getAuthorities().isEmpty()
      && isUser( auth, userName ) ) {
      roles = new LinkedHashSet<>();
      for ( GrantedAuthority a : auth.getAuthorities() ) {
        roles.add( a.getAuthority() );
      }
    } else {
      roles = userRoleListService() == null ? Collections.emptyList()
        : userRoleListService().getRolesForUser( tenant, userName );
    }
    Set<String> tenanted = new LinkedHashSet<>();
    for ( String role : roles ) {
      tenanted.add( roleNames.isValid( role ) ? role : roleNames.getPrincipleId( tenant, role ) );
    }
    return tenanted;
  }

  /**
   * Whether the authentication is this (tenant-qualified) user. Spring Security usually names users without their
   * tenant, so a bare name only matches if the current Pentaho session is in the user's tenant: the same name in
   * another tenant is someone else.
   */
  private boolean isUser( Authentication auth, String userName ) {
    String name = auth.getName();
    if ( name == null ) {
      return false;
    }
    if ( name.equals( userName ) ) {
      return true;
    }
    if ( userNames.isValid( name ) || !name.equals( userNames.getPrincipleName( userName ) ) ) {
      return false;
    }
    ITenant tenant = userNames.getTenant( userName );
    String sessionTenant = currentTenantId();
    return tenant != null && sessionTenant != null && sessionTenant.equals( tenant.getId() );
  }

  /**
   * The tenant of the current Pentaho session; without one, the default tenant, as JcrTenantUtils#getTenant (system
   * sessions, SecurityHelper#runAsSystem, have none). Overridable for tests.
   */
  protected String currentTenantId() {
    org.pentaho.platform.api.engine.IPentahoSession session =
      org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession();
    Object id = session == null ? null
      : session.getAttribute( org.pentaho.platform.api.engine.IPentahoSession.TENANT_ID_KEY );
    if ( id != null ) {
      return id.toString();
    }
    if ( session == null ) {
      return null;
    }
    ITenant defaultTenant = org.pentaho.platform.repository2.unified.jcr.JcrTenantUtils.getDefaultTenant();
    return defaultTenant == null ? null : defaultTenant.getId();
  }

  private UserDetails userDetails( String name ) {
    // the user Spring Security already authenticated needs no lookup (SpringSecurityPrincipalProvider did the same);
    // while the platform starts, before the user details service can be looked up, it is the only one known
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if ( auth != null && auth.getPrincipal() instanceof UserDetails && isUser( auth, name ) ) {
      return (UserDetails) auth.getPrincipal();
    }
    if ( userDetailsService() == null ) {
      return null;
    }
    try {
      return userDetailsService().loadUserByUsername( name );
    } catch ( UsernameNotFoundException e ) {
      return null;
    }
  }
}
