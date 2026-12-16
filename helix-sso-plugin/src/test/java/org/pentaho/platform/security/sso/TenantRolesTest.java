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

import org.apache.commons.logging.Log;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.plugin.services.security.userrole.ChainedUserDetailsService;
import org.pentaho.platform.plugin.services.security.userrole.CompositeUserRoleListService;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.NoOpPasswordEncoder;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Several Entra tenants on one registration: what each one's groups and app roles are worth (CWBA-402). */
public class TenantRolesTest {

  private static final String HOME = "72f988bf-86f1-41af-91ab-2d7cd011db47";
  private static final String PARTNER = "0a0a0a0a-0000-4000-8000-00000000000a";
  private static final String STRANGER = "0bad0bad-0000-4000-8000-000000000bad";
  private static final String OID = "11111111-aaaa-4aaa-8aaa-000000000001";
  private static final List<String> ALL = List.of( "admins", "keepers", "authors" );
  private static final Set<String> DEFAULT = Set.of( "Authenticated" );

  private final List<String> logged = new ArrayList<>();
  private final List<String> lookedUp = new ArrayList<>();
  private boolean serverDown;
  private final InMemoryPersistence repo = new InMemoryPersistence();
  private FederatedUserStore store;
  private SsoSettings settings;
  private TenantRoles roles;

  @Before
  public void start() {
    store = new FederatedUserStore( repo, null, true, Clock.systemUTC() );
  }

  /** "ms" lets in the tenants given; its shared map has an administrator by name, one by permission, and an author. */
  private static Properties properties( String tenant, String allowed, String... extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "ms,kc" );
    p.setProperty( "sso.registration.ms.provider", "entra" );
    p.setProperty( "sso.registration.ms.tenant", tenant );
    p.setProperty( "sso.registration.ms.client-id", "helix" );
    p.setProperty( "sso.registration.ms.allow-unlisted-domains", "true" );
    if ( allowed != null ) {
      p.setProperty( "sso.registration.ms.allowed-tenants", allowed );
    }
    p.setProperty( "sso.registration.kc.issuer-uri", "https://idp.example/kc" );
    p.setProperty( "sso.registration.kc.client-id", "helix" );
    p.setProperty( "sso.role-map.admins", "Administrator" );
    p.setProperty( "sso.role-map.keepers", "Key Keeper" );
    p.setProperty( "sso.role-map.authors", "Report Author" );
    for ( int i = 0; i < extra.length; i += 2 ) {
      p.setProperty( extra[ i ].startsWith( "sso." ) ? extra[ i ] : "sso.registration.ms." + extra[ i ], extra[ i + 1 ] );
    }
    return p;
  }

  private HelixOidcUserService service( Properties p ) {
    settings = new SsoSettings( p, n -> null );
    Log log = (Log) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { Log.class }, ( proxy, method, args ) -> {
      if ( args != null ) {
        logged.add( method.getName() + " " + args[ 0 ] );
      }
      return method.getReturnType() == boolean.class ? Boolean.TRUE : null;
    } );
    RoleMapper mapper = new RoleMapper( settings );
    roles = new TenantRoles( settings, mapper, role -> {
      lookedUp.add( role );
      if ( serverDown ) {
        throw new IllegalStateException( "repository down" );
      }
      return role.equals( "Key Keeper" ) || role.equals( "Boss" );
    }, Clock.systemUTC(), log );
    store.setRoleFilter( roles );
    return new HelixOidcUserService( settings, mapper, store, name -> false, name -> { }, new GraphGroups(),
      new NamedUserRoles( settings ), roles );
  }

  private HelixOidcUserService several( String allowed, String... extra ) {
    return service( properties( "organizations", allowed, extra ) );
  }

  private static OidcUser user( String tenant, List<String> groups ) {
    Map<String, Object> claims = new HashMap<>( Map.of( "sub", "sub-" + tenant, "oid", OID, "preferred_username", tenant + "@example.com",
      "groups", groups ) );
    claims.put( "tid", tenant );
    return new DefaultOidcUser( List.of(), new OidcIdToken( "id", Instant.now(), Instant.now().plusSeconds( 60 ), claims ), "sub" );
  }

  private static Set<String> signIn( HelixOidcUserService s, OidcUser user, String idp ) {
    return s.toPentahoUser( user, idp ).getAuthorities().stream().map( GrantedAuthority::getAuthority ).collect( Collectors.toSet() );
  }

  private static Set<String> signIn( HelixOidcUserService s, String tenant ) {
    return signIn( s, user( tenant, ALL ), "ms" );
  }

  private long count( String level, String text ) {
    return logged.stream().filter( l -> l.startsWith( level ) && l.contains( text ) ).count();
  }

  // --- signing in ---

  @Test
  public void aForeignTenantCannotHandOutAdministratorRoles() {
    HelixOidcUserService s = several( HOME + "," + PARTNER, "admin-tenants", HOME.toUpperCase() );
    assertEquals( Set.of( "Administrator", "Key Keeper", "Report Author", "Authenticated" ), signIn( s, HOME ) );
    assertEquals( "by name and by permission", Set.of( "Report Author", "Authenticated" ), signIn( s, PARTNER ) );
    assertEquals( 1, count( "warn", "from tenant " + PARTNER + ": administrator roles [Administrator, Key Keeper] are not given" ) );
    assertEquals( 0, count( "warn", HOME ) );
  }

  @Test
  public void untilATenantIsNamedNobodyGetsAdministratorRoles() {
    HelixOidcUserService s = several( HOME + "," + PARTNER );
    for ( String tenant : List.of( HOME, PARTNER ) ) {
      assertEquals( Set.of( "Report Author", "Authenticated" ), signIn( s, tenant ) );
    }
  }

  @Test
  public void aTenantsOwnMapIsTheOnlyOneForIt() {
    HelixOidcUserService s = several( HOME + "," + PARTNER, "admin-tenants", HOME,
      "tenant-role-map." + PARTNER.toUpperCase() + ".authors", "Business Analyst",
      "tenant-role-map." + PARTNER + ".team.leads", "Administrator" );
    assertEquals( Set.of( "Business Analyst", "Authenticated" ), signIn( s, PARTNER ) );
    assertEquals( "said for this tenant, so it counts", Set.of( "Administrator", "Authenticated" ),
      signIn( s, user( PARTNER, List.of( "team.leads" ) ), "ms" ) );
    assertEquals( "the others keep the shared map", Set.of( "Report Author", "Authenticated" ),
      signIn( s, user( HOME, List.of( "authors", "team.leads" ) ), "ms" ) );
    // also with a tenant that is in admin-tenants
    s = several( HOME + "," + PARTNER, "admin-tenants", HOME, "tenant-role-map." + HOME + ".authors", "Business Analyst" );
    assertEquals( Set.of( "Business Analyst", "Authenticated" ), signIn( s, HOME ) );
  }

  @Test
  public void aTenantNobodyNamedGetsOnlyTheDefaultRole() {
    HelixOidcUserService s = several( "*, " + PARTNER, "admin-tenants", HOME );
    assertEquals( DEFAULT, signIn( s, STRANGER ) );
    assertEquals( 1, count( "warn", "from tenant " + STRANGER + ": only the default role is given" ) );
    assertEquals( "named in allowed-tenants beside *", Set.of( "Report Author", "Authenticated" ), signIn( s, PARTNER ) );
    assertEquals( "named in admin-tenants", Set.of( "Administrator", "Key Keeper", "Report Author", "Authenticated" ), signIn( s, HOME ) );
    s = several( "*", "tenant-role-map." + STRANGER + ".authors", "Business Analyst", "tenant-domains." + PARTNER, "example.com" );
    assertEquals( "named by a map of its own", Set.of( "Business Analyst", "Authenticated" ), signIn( s, STRANGER ) );
  }

  @Test
  public void theTenantIsReadFromTheIdTokenOnly() {
    HelixOidcUserService s = several( HOME + "," + PARTNER, "admin-tenants", HOME );
    OidcUser partner = user( PARTNER, ALL );
    OidcUser claiming = new DefaultOidcUser( List.of(), partner.getIdToken(), new OidcUserInfo( Map.of( "sub", "sub-" + PARTNER, "tid", HOME ) ), "sub" );
    assertEquals( Set.of( "Report Author", "Authenticated" ), signIn( s, claiming, "ms" ) );
  }

  @Test
  public void whenTheServerCannotSayWhatARoleIsOnlyTheDefaultRoleIsGiven() {
    HelixOidcUserService s = several( HOME + "," + PARTNER, "admin-tenants", HOME );
    serverDown = true;
    assertEquals( DEFAULT, signIn( s, PARTNER ) );
    assertEquals( 1, count( "error", "could not say which of" ) );
    assertEquals( "nothing to look up for the administrators' tenant", 4, signIn( s, HOME ).size() );
    assertEquals( DEFAULT, signIn( s, user( PARTNER, List.of() ), "ms" ) );
    assertEquals( "nor without a mapped role", 1, count( "error", "could not say which of" ) );
  }

  @Test
  public void aRegistrationsOwnMapIsSharedByItsTenantsToo() {
    HelixOidcUserService s = several( HOME + "," + PARTNER, "role-map.admins", "Administrator,Report Author" );
    assertEquals( Set.of( "Report Author", "Authenticated" ), signIn( s, PARTNER ) );
  }

  /**
   * API bearer tokens are mapped by {@link RoleMapper} alone, without the rules of this class. That is safe
   * only as long as a registration for several tenants cannot accept them. Whoever lifts this limit has to
   * use {@link TenantRoles#rolesFor} in {@link BearerTokenAuthenticator} first.
   */
  @Test
  public void severalTenantsCannotUseBearerTokens() {
    for ( String tenant : List.of( "organizations", "common" ) ) {
      for ( String allowed : List.of( HOME, HOME + "," + PARTNER, "*" ) ) {
        try {
          new SsoSettings( properties( tenant, allowed, "bearer-audience", "api://helix" ), n -> null );
          fail( "bearer tokens need the rules for several tenants" );
        } catch ( IllegalStateException e ) {
          assertTrue( e.getMessage(), e.getMessage().contains( "bearer-audience is not supported with a multi-tenant" ) );
        }
      }
    }
  }

  // --- unchanged ---

  @Test
  public void oneTenantAndOtherProvidersAreExactlyAsBefore() {
    Set<String> everything = Set.of( "Administrator", "Key Keeper", "Report Author", "Authenticated" );
    String[] ignored = { "admin-tenants", PARTNER, "tenant-role-map." + HOME + ".authors", "Business Analyst" };
    for ( String[] extra : new String[][] { {}, ignored } ) {
      assertEquals( everything, signIn( service( properties( HOME, null, extra ) ), HOME ) );
      assertEquals( everything, signIn( several( HOME, extra ), HOME ) );
      assertEquals( everything, signIn( service( properties( HOME, null, extra ) ), user( HOME + "-kc", ALL ), "kc" ) );
      assertEquals( Set.of( "Administrator", "Key Keeper", "Report Author", "Authenticated" ), Set.copyOf( store.rolesFor( HOME + "@example.com" ) ) );
    }
    assertEquals( "the server is not even asked", List.of(), lookedUp );
    assertEquals( List.of(), logged );
  }

  // --- roles kept from an earlier sign-in ---

  private void kept( String name, String idp, String tenant ) {
    store.record( name, List.of( "Administrator", "Key Keeper", "Report Author", "Authenticated" ), idp, "sub-" + name, tenant,
      tenant == null ? null : OID, null );
  }

  @Test
  public void keptRolesFollowTheSameRules() {
    kept( "home", "ms", HOME );
    kept( "partner", "ms", PARTNER );
    kept( "old", "ms", null );
    kept( "kim", "kc", null );
    several( HOME + "," + PARTNER, "admin-tenants", HOME );
    assertEquals( 4, store.rolesFor( "home" ).size() );
    assertEquals( List.of( "Report Author", "Authenticated" ), store.rolesFor( "partner" ) );
    assertEquals( "of another provider", 4, store.rolesFor( "kim" ).size() );
    assertEquals( List.of( "home", "kim" ), store.usersInRole( "Administrator" ) );
    assertEquals( List.of( "Report Author", "Authenticated" ),
      store.users().stream().filter( u -> u.getName().equals( "partner" ) ).findFirst().get().getRoles() );
    assertEquals( Set.of( "Report Author", "Authenticated" ), new FederatedUserDetailsService( store ).loadUserByUsername( "partner" )
      .getAuthorities().stream().map( GrantedAuthority::getAuthority ).collect( Collectors.toSet() ) );
    assertFalse( "a tenant that is not known yet", store.rolesFor( "old" ).contains( "Administrator" ) );
    assertEquals( "what is stored stays, so a setting added later gives it back", 4, repo.saved.get( "partner" ).getRoles().size() );
    for ( int i = 0; i < 5; i++ ) {
      store.rolesFor( "partner" );
    }
    assertEquals( "said once, not at every read", 1, count( "warn", "SSO user 'partner'" ) );

    several( "*" );
    assertEquals( List.of( "Authenticated" ), store.rolesFor( "partner" ) );
    several( HOME + "," + PARTNER, "tenant-role-map." + PARTNER + ".x", "Report Author" );
    assertEquals( List.of( "Report Author", "Authenticated" ), store.rolesFor( "partner" ) );
    several( HOME + "," + PARTNER );
    serverDown = true;
    assertEquals( List.of( "Authenticated" ), store.rolesFor( "partner" ) );
  }

  @Test
  public void rolesGivenInHelixItselfAreNeverTakenAway() {
    // suzy has a local account with roles an administrator gave her; she also signed in through the partner's tenant
    kept( "suzy", "ms", PARTNER );
    kept( "partner", "ms", PARTNER );
    several( HOME + "," + PARTNER );
    IUserRoleListService local = mock( IUserRoleListService.class );
    when( local.getRolesForUser( any(), eq( "suzy" ) ) ).thenReturn( List.of( "Administrator", "Key Keeper" ) );
    when( local.getRolesForUser( any(), eq( "partner" ) ) ).thenReturn( List.of() );
    CompositeUserRoleListService platform = new CompositeUserRoleListService( List.of( local, new FederatedUserRoleListService( store ) ) );
    assertEquals( Set.of( "Administrator", "Key Keeper" ), Set.copyOf( platform.getRolesForUser( null, "suzy" ) ) );
    assertEquals( Set.of( "Report Author", "Authenticated" ), Set.copyOf( platform.getRolesForUser( null, "partner" ) ) );

    InMemoryUserDetailsManager accounts = new InMemoryUserDetailsManager(
      User.withUsername( "suzy" ).password( "pw" ).authorities( "Administrator" ).build() );
    ChainedUserDetailsService details = new ChainedUserDetailsService( List.of( accounts, new FederatedUserDetailsService( store ) ) );
    assertEquals( "Administrator", details.loadUserByUsername( "suzy" ).getAuthorities().iterator().next().getAuthority() );
  }

  // --- finding and mending it ---

  @Test
  public void aLocalAdministratorCanStillSignInAndMendIt() {
    HelixOidcUserService s = several( HOME + "," + PARTNER );
    serverDown = true;
    assertFalse( signIn( s, HOME ).contains( "Administrator" ) );
    // the password form, with local accounts first and SSO users behind them, as on the server
    InMemoryUserDetailsManager accounts = new InMemoryUserDetailsManager(
      User.withUsername( "admin" ).password( "pw" ).authorities( "Administrator" ).build() );
    DaoAuthenticationProvider form = new DaoAuthenticationProvider(
      new ChainedUserDetailsService( List.of( accounts, new FederatedUserDetailsService( store ) ) ) );
    form.setPasswordEncoder( NoOpPasswordEncoder.getInstance() );
    assertTrue( new ProviderManager( form ).authenticate( new UsernamePasswordAuthenticationToken( "admin", "pw" ) ).getAuthorities()
      .stream().anyMatch( a -> "Administrator".equals( a.getAuthority() ) ) );
    serverDown = false;
    // the one line the log asks for
    settings.replaceWith( new SsoSettings( properties( "organizations", HOME + "," + PARTNER, "admin-tenants", HOME ), n -> null ) );
    assertTrue( signIn( s, HOME ).contains( "Administrator" ) );
    assertFalse( signIn( s, PARTNER ).contains( "Administrator" ) );
  }

  @Test
  public void theLogNamesTheSettingWithALineToCopy() {
    several( HOME + "," + PARTNER );
    List<String> problems = roles.problems( true );
    assertEquals( problems.toString(), 1, problems.size() );
    assertTrue( problems.get( 0 ), problems.get( 0 ).contains( "[Administrator, Key Keeper]" )
      || problems.get( 0 ).contains( "[Key Keeper, Administrator]" ) );
    assertTrue( problems.get( 0 ).endsWith( "sso.registration.ms.admin-tenants=<your directory (tenant) id>" ) );
    roles.report( true );
    assertEquals( 1, count( "error", "admin-tenants=" ) );

    lookedUp.clear();
    several( HOME + "," + PARTNER );
    assertTrue( "before the server is ready: by name", roles.problems( false ).get( 0 ).contains( "[Administrator]" ) );
    assertEquals( List.of(), lookedUp );
    serverDown = true;
    assertTrue( roles.problems( true ).stream().anyMatch( p -> p.contains( "could not check" ) && p.contains( "Key Keeper" ) ) );

    several( HOME + "," + PARTNER, "admin-tenants", HOME );
    assertEquals( List.of(), roles.problems( true ) );
    several( HOME );
    assertEquals( List.of(), roles.problems( true ) );
    several( HOME, "admin-tenants", HOME );
    assertTrue( "set, but without effect", roles.problems( true ).get( 0 ).contains( "are not used" ) );
  }

  @Test
  public void thePluginAsksTheSameRulesAtSignInAndForKeptRoles() throws Exception {
    String xml = Files.readString( Path.of( "src/main/plugin/plugin.spring.xml" ) );
    assertTrue( xml.contains( "<property name=\"roleFilter\" ref=\"tenantRoles\"/>" ) );
    assertTrue( xml.contains( "<constructor-arg ref=\"tenantRoles\"/>" ) );
  }

  @Test
  public void theSettingsAreChecked() {
    for ( String[] bad : new String[][] { { "admin-tenants", "*" }, { "admin-tenants", "contoso.com" },
      { "tenant-role-map.contoso.authors", "Report Author" }, { "tenant-role-map." + HOME, "Report Author" },
      { "tenant-role-map." + HOME + ".", "Report Author" } } ) {
      try {
        several( "*", bad );
        fail( "expected a refusal of " + String.join( "=", bad ) );
      } catch ( IllegalStateException e ) {
        assertTrue( e.getMessage(), e.getMessage().contains( "sso.registration.ms." + bad[ 0 ].substring( 0, 12 ) ) );
      }
    }
  }
}
