/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import org.junit.Test;
import org.pentaho.platform.api.engine.IPlatformReadyListener;
import org.pentaho.platform.api.engine.IPluginLifecycleListener;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Roles for people named by their email address, for Google (CWBA-355). */
public class NamedUserRolesTest {

  private static final String GINA = "gina@example.com";
  private static final Set<String> NAMED = Set.of( "Report Author", "Authenticated" );
  private static final Set<String> DEFAULT = Set.of( "Authenticated" );

  private final InMemoryPersistence repo = new InMemoryPersistence();
  private final FederatedUserStore store = new FederatedUserStore( repo, null, true, java.time.Clock.systemUTC() );
  private Supplier<String> administrator = () -> "Administrator";

  /** Google registrations "google" and "google2", and "kc" whose names are emails too; extra full settings. */
  private static SsoSettings settings( String... extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "google,google2,kc" );
    for ( String id : List.of( "google", "google2" ) ) {
      p.setProperty( "sso.registration." + id + ".provider", "google" );
      p.setProperty( "sso.registration." + id + ".client-id", "helix" );
      p.setProperty( "sso.registration." + id + ".allowed-domains", "*" );
    }
    p.setProperty( "sso.registration.kc.issuer-uri", "https://idp.example/kc" );
    p.setProperty( "sso.registration.kc.client-id", "helix" );
    p.setProperty( "sso.registration.kc.user-name-claim", "email" );
    for ( int i = 0; i < extra.length; i += 2 ) {
      p.setProperty( extra[ i ], extra[ i + 1 ] );
    }
    return new SsoSettings( p, n -> null );
  }

  private HelixOidcUserService service( String... extra ) {
    SsoSettings settings = settings( extra );
    return new HelixOidcUserService( settings, new RoleMapper( settings ), store, name -> false, name -> { },
      new GraphGroups(), new NamedUserRoles( settings, administrator, List::of ), new TenantRoles( settings, new RoleMapper( settings ) ) );
  }

  private static String entry( String email ) {
    return "sso.registration.google.user-roles." + email;
  }

  private static Map<String, Object> claims( String sub, String email ) {
    Map<String, Object> claims = new HashMap<>();
    claims.put( "sub", sub );
    claims.put( "email", email );
    claims.put( "email_verified", true );
    claims.put( "hd", "example.com" );
    return claims;
  }

  private static OidcUser user( Map<String, Object> claims ) {
    return new DefaultOidcUser( List.of(), new OidcIdToken( "id", Instant.now(), Instant.now().plusSeconds( 60 ), claims ), "sub" );
  }

  private static Set<String> signIn( HelixOidcUserService s, Map<String, Object> claims, String idp ) {
    return s.toPentahoUser( user( claims ), idp ).getAuthorities().stream().map( GrantedAuthority::getAuthority )
      .collect( Collectors.toSet() );
  }

  private static void assertRefused( String code, HelixOidcUserService s, Map<String, Object> claims ) {
    try {
      signIn( s, claims, "google" );
      fail( "expected " + code );
    } catch ( OAuth2AuthenticationException e ) {
      assertEquals( code, e.getError().getErrorCode() );
    }
  }

  // --- who gets the roles ---

  @Test
  public void theNamedPersonGetsTheRolesBesidesTheDefaultOne() {
    HelixOidcUserService s = service( entry( "Gina@Example.com" ), "Report Author, Power User" );
    assertEquals( Set.of( "Report Author", "Power User", "Authenticated" ), signIn( s, claims( "g-1", "gina@EXAMPLE.com" ), "google" ) );
    assertEquals( Set.of( "Report Author", "Power User", "Authenticated" ), Set.copyOf( store.rolesFor( "gina@EXAMPLE.com" ) ) );
    assertEquals( DEFAULT, signIn( s, claims( "g-2", "gus@example.com" ), "google" ) );
  }

  /** CWBA-1389: with require-mapped-group, a role by name is a role: the named person is let in, the others aren't. */
  @Test
  public void requireMappedGroupLetsInSomeoneWithARoleByName() {
    HelixOidcUserService s = service( entry( GINA ), "Report Author", "sso.registration.google.require-mapped-group", "true" );
    assertEquals( NAMED, signIn( s, claims( "g-1", GINA ), "google" ) );
    assertRefused( HelixOidcUserService.NO_MAPPED_GROUP, s, claims( "g-2", "gus@example.com" ) );
    assertFalse( store.knows( "gus@example.com" ) );
  }

  @Test
  public void onlyAnAddressVerifiedInTheIdTokenCounts() {
    HelixOidcUserService s = service( entry( GINA ), "Report Author", "sso.registration.google.trust-unverified-email", "true" );
    Map<String, Object> unverified = claims( "g-1", GINA );
    unverified.put( "email_verified", false );
    assertEquals( "trust-unverified-email lets them in, without the roles", DEFAULT, signIn( s, unverified, "google" ) );
    unverified.remove( "email_verified" );
    assertEquals( DEFAULT, signIn( s, unverified, "google" ) );
    // only the unsigned userinfo answer says the address, or that it is verified
    OidcUser userinfo = new DefaultOidcUser( List.of(), user( unverified ).getIdToken(),
      new OidcUserInfo( Map.of( "sub", "g-1", "email", GINA, "email_verified", true ) ), "sub" );
    assertEquals( 1, s.toPentahoUser( userinfo, "google" ).getAuthorities().size() );
    assertEquals( NAMED, signIn( s, claims( "g-1", GINA ), "google" ) );
  }

  @Test
  public void googleMustRunTheAddress() {
    HelixOidcUserService s = service( entry( "gina@elsewhere.example" ), "Report Author", entry( "gus@gmail.com" ), "Report Author",
      entry( "eve@gmail.com.example" ), "Report Author" );
    Map<String, Object> other = claims( "g-1", "gina@elsewhere.example" );
    other.remove( "hd" );
    assertEquals( "Google checked this mailbox once; it may have a new owner", DEFAULT, signIn( s, other, "google" ) );
    other.put( "hd", " " );
    assertEquals( DEFAULT, signIn( s, other, "google" ) );
    Map<String, Object> gmail = claims( "g-2", "gus@gmail.com" );
    gmail.remove( "hd" );
    assertEquals( NAMED, signIn( s, gmail, "google" ) );
    Map<String, Object> lookalike = claims( "g-3", "eve@gmail.com.example" );
    lookalike.remove( "hd" );
    assertEquals( DEFAULT, signIn( s, lookalike, "google" ) );
  }

  @Test
  public void theSameAddressFromAnotherProviderGetsNothing() {
    HelixOidcUserService s = service( entry( GINA ), "Report Author", entry( "gus@example.com" ), "Report Author" );
    assertEquals( DEFAULT, signIn( s, claims( "k-1", GINA ), "kc" ) );
    assertEquals( "another Google registration is another provider", DEFAULT, signIn( s, claims( "g-2", "gus@example.com" ), "google2" ) );
    // and their names are taken now: the Google account is refused instead of sharing them
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, claims( "g-1", GINA ) );
  }

  @Test
  public void removingTheEntryTakesTheRoleAwayAtTheNextSignIn() {
    assertEquals( NAMED, signIn( service( entry( GINA ), "Report Author" ), claims( "g-1", GINA ), "google" ) );
    assertEquals( DEFAULT, signIn( service(), claims( "g-1", GINA ), "google" ) );
    assertEquals( List.of( "Authenticated" ), store.rolesFor( GINA ) );
    assertEquals( "an empty entry gives nothing", DEFAULT, signIn( service( entry( GINA ), "" ), claims( "g-1", GINA ), "google" ) );
  }

  // --- an address that has a new owner ---

  @Test
  public void aNewOwnerOfTheAddressIsRefused() {
    HelixOidcUserService s = service( entry( GINA ), "Report Author" );
    assertEquals( NAMED, signIn( s, claims( "g-1", GINA ), "google" ) );
    FederatedUser before = store.user( GINA );
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, claims( "g-new", GINA ) );
    assertEquals( "nothing changes for the first owner", before, store.user( GINA ) );
    assertEquals( NAMED, signIn( s, claims( "g-1", GINA ), "google" ) );
  }

  @Test
  public void aNewOwnerWritingTheAddressInOtherCaseGetsNoRoles() {
    HelixOidcUserService s = service( entry( GINA ), "Report Author" );
    assertEquals( NAMED, signIn( s, claims( "g-1", GINA ), "google" ) );
    assertEquals( "another user name, so let in, but not with the roles", DEFAULT, signIn( s, claims( "g-new", "Gina@example.com" ), "google" ) );
    // the same person in other case is still the same person
    store.remove( "Gina@example.com" );
    assertEquals( NAMED, signIn( s, claims( "g-1", "GINA@example.com" ), "google" ) );
  }

  @Test
  public void theUsersMustBeReadableBeforeAFirstSignIn() {
    repo.saved.put( GINA, new FederatedUser( GINA, List.of(), "google", "g-1", null, Instant.now().minusSeconds( 60 ) ) );
    repo.down = true;
    HelixOidcUserService s = service( entry( GINA ), "Report Author" );
    assertRefused( HelixOidcUserService.CHECK_FAILED, s, claims( "g-new", GINA ) );
    repo.down = false;
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, claims( "g-new", GINA ) );
  }

  @Test
  public void anOwnerBoundOnAnotherServerAMomentAgoIsSeen() {
    HelixOidcUserService s = service( entry( GINA ), "Report Author" );
    assertFalse( store.knows( GINA ) );
    repo.saved.put( GINA, new FederatedUser( GINA, List.of(), "google", "g-1", null, Instant.now().minusSeconds( 1 ) ) );
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, claims( "g-new", GINA ) );
    assertEquals( DEFAULT, signIn( s, claims( "g-new", "Gina@example.com" ), "google" ) );
  }

  // --- the administrator role ---

  @Test
  public void theAdministratorRoleIsNeverGiven() {
    String roles = "Administrator,administrator,Report Author";
    assertEquals( NAMED, signIn( service( entry( GINA ), roles ), claims( "g-1", GINA ), "google" ) );
    administrator = () -> "Boss";
    assertEquals( NAMED, signIn( service( entry( GINA ), roles + ",Boss" ), claims( "g-1", GINA ), "google" ) );
    // its name is not known: give none rather than perhaps that one
    for ( Supplier<String> unknown : List.<Supplier<String>>of( () -> null, () -> " ", () -> {
      throw new IllegalStateException( "not ready" );
    } ) ) {
      administrator = unknown;
      assertEquals( DEFAULT, signIn( service( entry( GINA ), roles ), claims( "g-1", GINA ), "google" ) );
    }
  }

  // --- start-up checks ---

  @Test
  public void unknownRolesAndTheAdministratorAreReported() {
    NamedUserRoles roles = new NamedUserRoles( settings( entry( GINA ), "Report Author,Reprot Author", entry( "gus@example.com" ),
      "report author,Administrator" ), () -> "Administrator", List::of );
    List<String> problems = roles.problems( Set.of( "Report Author", "Administrator" ) );
    assertEquals( problems.toString(), 3, problems.size() );
    for ( String named : List.of( "'Reprot Author'", "'report author'", "'Administrator' is never given" ) ) {
      assertTrue( named, problems.stream().anyMatch( p -> p.contains( named ) && p.contains( "sso.registration.google.user-roles" ) ) );
    }
    assertEquals( "the server's roles could not be read: only what is wrong anyway", 1, roles.problems( Set.of() ).size() );
  }

  @Test
  public void thePlatformIsAskedOnlyWhenThereAreEntriesAndAFailureIsSurvived() {
    List<String> asked = new ArrayList<>();
    new NamedUserRoles( settings(), () -> "Administrator", () -> {
      asked.add( "asked" );
      return List.of();
    } ).report();
    assertEquals( List.of(), asked );
    new NamedUserRoles( settings( entry( GINA ), "X" ), () -> "Administrator", () -> {
      asked.add( "asked" );
      throw new IllegalStateException( "LDAP down" );
    } ).report();
    assertEquals( List.of( "asked" ), asked );
  }

  @Test
  public void aMisspeltRoleAlreadyGivenToSomeoneIsStillUnknown() throws Exception {
    store.record( GINA, List.of( "Reprot Author" ), "google", "g-1", null );
    FederatedUserRoleListService service = new FederatedUserRoleListService( store );
    assertEquals( List.of(), FederatedUserRoleListService.without( service::getAllRoles ) );
    assertEquals( List.of( "Reprot Author" ), service.getAllRoles() );
  }

  @Test
  public void thePlatformCanMakeTheListenerNamedInPluginXml() throws Exception {
    Matcher m = Pattern.compile( "<lifecycle-listener class=\"([^\"]+)\"/>" ).matcher( Files.readString( Path.of( "src/main/plugin/plugin.xml" ) ) );
    assertTrue( m.find() );
    Object listener = Class.forName( m.group( 1 ) ).getDeclaredConstructor().newInstance();
    ( (IPluginLifecycleListener) listener ).init();
    ( (IPluginLifecycleListener) listener ).loaded();
    ( (IPlatformReadyListener) listener ).ready();
  }

  // --- settings ---

  @Test
  public void entriesAreChecked() {
    for ( String[] bad : List.of(
      new String[] { "sso.registration.kc.user-roles." + GINA, "Report Author" },
      new String[] { entry( GINA ), "Report Author", "sso.registration.google.user-name-claim", "sub" },
      new String[] { entry( GINA ), "Report Author", "sso.user-store", "none" },
      new String[] { entry( "gina" ), "Report Author" },
      new String[] { entry( "*@example.com," ), "Report Author" },
      new String[] { entry( GINA ), "Report Author", entry( "GINA@example.com" ), "Power User" } ) ) {
      try {
        settings( bad );
        fail( "expected a refusal of " + String.join( " ", bad ) );
      } catch ( IllegalStateException e ) {
        assertTrue( e.getMessage(), e.getMessage().contains( "user-roles" ) );
      }
    }
  }
}
