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

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.LinkedHashSet;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoPrincipalSource.Kind;
import org.pentaho.platform.security.userroledao.DefaultTenantedPrincipleNameResolver;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

@SuppressWarnings( "nls" )
public class SpringSecurityPrincipalSourceTest {

  private static final String SUZY = "suzy-/pentaho/acme";

  private UserDetailsService users;

  private IUserRoleListService roles;

  private String sessionTenant;

  private SpringSecurityPrincipalSource source( boolean skipVerification ) {
    return new SpringSecurityPrincipalSource( users, roles, new DefaultTenantedPrincipleNameResolver(),
      new DefaultTenantedPrincipleNameResolver( DefaultTenantedPrincipleNameResolver.ALTERNATE_DELIMETER ),
      skipVerification ) {
      @Override
      protected String currentTenantId() {
        return sessionTenant;
      }
    };
  }

  @Before
  public void setUp() {
    users = mock( UserDetailsService.class );
    when( users.loadUserByUsername( anyString() ) ).thenAnswer( call -> {
      if ( SUZY.equals( call.getArgument( 0 ) ) ) {
        return new User( SUZY, "x", Arrays.asList() );
      }
      throw new UsernameNotFoundException( "no" );
    } );
    roles = mock( IUserRoleListService.class );
    when( roles.getRolesForUser( any( ITenant.class ), anyString() ) ).thenReturn( Arrays.asList() );
    when( roles.getRolesForUser( any( ITenant.class ), org.mockito.ArgumentMatchers.eq( SUZY ) ) )
      .thenReturn( Arrays.asList( "Authenticated", "Report Author" ) );
  }

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  public void kinds() {
    SpringSecurityPrincipalSource source = source( false );
    assertEquals( Kind.USER, source.kind( SUZY ) );
    assertEquals( "unknown users are not users", Kind.UNKNOWN, source.kind( "mallory-/pentaho/acme" ) );
    assertEquals( Kind.ROLE, source.kind( "Authenticated_/pentaho/acme" ) );
    assertEquals( Kind.UNKNOWN, source.kind( "administrators" ) );
    assertEquals( Kind.UNKNOWN, source.kind( "suzy" ) );
    assertEquals( "skipUserVerification", Kind.USER, source( true ).kind( "mallory-/pentaho/acme" ) );
  }

  @Test
  public void rolesComeFromTheUserRoleListServiceTenantQualified() {
    assertEquals( new LinkedHashSet<>( Arrays.asList( "Authenticated_/pentaho/acme", "Report Author_/pentaho/acme" ) ),
      source( false ).roles( SUZY ) );
  }

  @Test
  public void rolesComeFromTheAuthenticationWhenItIsThatUser() {
    SecurityContextHolder.getContext().setAuthentication( new UsernamePasswordAuthenticationToken( "suzy", "x",
      Arrays.asList( new SimpleGrantedAuthority( "Power User" ) ) ) );
    sessionTenant = "/pentaho/acme";
    assertEquals( "bare name, same tenant: the logged-in user's authorities",
      new LinkedHashSet<>( Arrays.asList( "Power User_/pentaho/acme" ) ), source( false ).roles( SUZY ) );

    sessionTenant = "/pentaho/duff";
    assertEquals( "the same name in another tenant is someone else",
      new LinkedHashSet<>( Arrays.asList( "Authenticated_/pentaho/acme", "Report Author_/pentaho/acme" ) ),
      source( false ).roles( SUZY ) );
  }

  @Test
  public void anotherUsersRolesAreTheirOwn() {
    SecurityContextHolder.getContext().setAuthentication( new UsernamePasswordAuthenticationToken( "admin", "x",
      Arrays.asList( new SimpleGrantedAuthority( "Administrator" ) ) ) );
    sessionTenant = "/pentaho/acme";
    assertEquals( new LinkedHashSet<>( Arrays.asList( "Authenticated_/pentaho/acme", "Report Author_/pentaho/acme" ) ),
      source( false ).roles( SUZY ) );
  }

  /**
   * While the platform starts, code runs as the single-tenant admin (SecurityHelper#runAsSystem) before the Spring
   * Security services can be looked up: that authenticated user, and its authorities, are still known.
   */
  @Test
  public void theSystemUserIsKnownBeforeTheServicesAre() {
    users = null;
    roles = null;
    User admin = new User( "admin", "", Arrays.asList( new SimpleGrantedAuthority( "Administrator" ) ) );
    SecurityContextHolder.getContext().setAuthentication(
      new UsernamePasswordAuthenticationToken( admin, null, admin.getAuthorities() ) );
    sessionTenant = "/pentaho/tenant0";
    SpringSecurityPrincipalSource source = source( false );
    assertEquals( Kind.USER, source.kind( "admin-/pentaho/tenant0" ) );
    assertEquals( new LinkedHashSet<>( Arrays.asList( "Administrator_/pentaho/tenant0" ) ),
      source.roles( "admin-/pentaho/tenant0" ) );
  }

  /** A Pentaho session without a tenant (runAsSystem's) is in the default tenant, as JcrTenantUtils#getTenant. */
  @Test
  public void aSessionWithoutATenantIsInTheDefaultTenant() {
    org.pentaho.platform.engine.core.system.PentahoSessionHolder.setSession(
      new org.pentaho.platform.engine.core.system.StandaloneSession( "admin" ) );
    try {
      SpringSecurityPrincipalSource source = new SpringSecurityPrincipalSource( users, roles,
        new DefaultTenantedPrincipleNameResolver(),
        new DefaultTenantedPrincipleNameResolver( DefaultTenantedPrincipleNameResolver.ALTERNATE_DELIMETER ), false );
      assertEquals( "/pentaho/tenant0", source.currentTenantId() );
    } finally {
      org.pentaho.platform.engine.core.system.PentahoSessionHolder.removeSession();
    }
  }
}
