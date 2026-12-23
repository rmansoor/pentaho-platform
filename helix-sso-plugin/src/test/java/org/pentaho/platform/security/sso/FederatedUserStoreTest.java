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

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.NoOpPasswordEncoder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class FederatedUserStoreTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  private final InMemoryPersistence repo = new InMemoryPersistence();
  private final MutableClock clock = new MutableClock();

  private FederatedUserStore store( boolean enabled ) {
    return new FederatedUserStore( repo, folder.getRoot().toPath().resolve( "none.properties" ), enabled, clock );
  }

  @Test
  public void rolesAreReplacedAtEachSignInAndKeptInTheRepository() {
    FederatedUserStore store = store( true );
    store.record( "alice", List.of( "Business Analyst", "Authenticated" ), "kc", "sub-" + "alice", "a@example.test" );
    store.record( "alice", List.of( "Report Author", "Authenticated" ), "kc", "sub-" + "alice", "a@example.test" );
    store.record( "carol", List.of( "Administrator", "Authenticated" ), "kc", "sub-" + "carol", null );

    assertEquals( List.of( "Report Author", "Authenticated" ), repo.saved.get( "alice" ).getRoles() );
    FederatedUserStore afterRestart = store( true );
    assertEquals( List.of( "Report Author", "Authenticated" ), afterRestart.rolesFor( "alice" ) );
    assertEquals( List.of( "alice", "carol" ), afterRestart.allUsers() );
    assertEquals( List.of( "alice" ), afterRestart.usersInRole( "Report Author" ) );
    assertEquals( List.of( "Report Author", "Authenticated", "Administrator" ), afterRestart.allRoles() );
    assertFalse( afterRestart.knows( "bob" ) );
    assertEquals( List.of(), afterRestart.rolesFor( "bob" ) );
  }

  @Test
  public void anotherServersSignInsAppearAfterTheReloadInterval() {
    FederatedUserStore store = store( true );
    assertFalse( store.knows( "dave" ) );
    repo.saved.put( "dave", new FederatedUser( "dave", List.of( "Authenticated" ), "kc", "sub-1", null, null ) );
    assertFalse( store.knows( "dave" ) );
    clock.advance( FederatedUserStore.RELOAD_EVERY.plusSeconds( 1 ) );
    assertTrue( store.knows( "dave" ) );
  }

  @Test
  public void aNameNotKnownIsLookedUpAtOnceAndAMissIsRememberedForAWhile() {
    // CWBA-607: a schedule runs on this server for someone who signed in on another one a moment ago
    FederatedUserStore store = store( true );
    store.record( "alice", List.of( "Authenticated" ), "kc", "sub-a", null );
    repo.saved.put( "dave", new FederatedUser( "dave", List.of( "Report Author" ), "kc", "sub-d", null, null ) );
    assertEquals( List.of( "Report Author" ), store.rolesFor( "dave" ) );
    assertTrue( store.knows( "dave" ) );
    assertEquals( "sub-d", store.binding( "dave" ).sub );
    int lookups = repo.lookups;
    assertTrue( "found once, then answered from memory", store.knows( "dave" ) );
    assertEquals( lookups, repo.lookups );

    assertFalse( store.knows( "erin" ) );
    assertFalse( store.knows( "erin" ) );
    assertEquals( "a miss is looked up once", lookups + 1, repo.lookups );
    repo.saved.put( "erin", new FederatedUser( "erin", List.of( "Authenticated" ), "kc", "sub-e", null, null ) );
    assertFalse( store.knows( "erin" ) );
    clock.advance( FederatedUserStore.MISS_RECHECK.plusSeconds( 1 ) );
    assertTrue( store.knows( "erin" ) );

    repo.down = true;
    assertFalse( "a repository failure is a miss, not an error", store.knows( "frank" ) );
    assertFalse( store( false ).knows( "dave" ) );
  }

  @Test
  public void aLookupThatAsksAboutUsersItselfIsAnsweredFromMemory() {
    FederatedUserStore[] store = new FederatedUserStore[ 1 ];
    InMemoryPersistence asking = new InMemoryPersistence() {
      @Override
      public FederatedUser load( String name ) {
        // as the repository's permission check does for the system user
        assertFalse( store[ 0 ].knows( "system-user" ) );
        return super.load( name );
      }
    };
    store[ 0 ] = new FederatedUserStore( asking, null, true, clock );
    assertFalse( store[ 0 ].knows( "hank" ) );
    assertEquals( 1, asking.lookups );
  }

  @Test
  public void aSignInHereWinsOverWhatALookupReads() {
    FederatedUserStore store = store( true );
    assertFalse( store.knows( "gina" ) );
    store.record( "gina", List.of( "Administrator" ), "kc", "sub-g", null );
    assertTrue( "a sign-in clears the remembered miss", store.knows( "gina" ) );
    assertEquals( List.of( "Administrator" ), store.rolesFor( "gina" ) );
  }

  @Test
  public void notReadyRepositoryIsRetried() {
    repo.down = true;
    FederatedUserStore store = store( true );
    assertFalse( store.knows( "alice" ) );
    repo.down = false;
    repo.saved.put( "alice", new FederatedUser( "alice", List.of( "Authenticated" ), "kc", "sub-1", null, null ) );
    assertTrue( store.knows( "alice" ) );
  }

  @Test
  public void refreshReadsAnotherServersSignInsAtOnceAndSaysWhenItCannot() {
    FederatedUserStore store = store( true );
    assertFalse( store.knows( "dave" ) );
    repo.saved.put( "dave", new FederatedUser( "dave", List.of( "Authenticated" ), "kc", "sub-1", null, null ) );
    assertTrue( store.refresh() );
    assertTrue( store.knows( "dave" ) );
    repo.down = true;
    assertFalse( store.refresh() );
    assertTrue( "what was known stays known", store.knows( "dave" ) );
    assertTrue( "nothing to read when the store is off", store( false ).refresh() );
  }

  @Test
  public void aSignInDuringAReloadIsKept() {
    FederatedUserStore[] store = new FederatedUserStore[ 1 ];
    FederatedUser old = new FederatedUser( "erin", List.of( "Authenticated" ), "ms", "sub-e", null, clock.instant().minusSeconds( 60 ) );
    boolean[] reading = { false };
    FederatedUserPersistence slow = new FederatedUserPersistence() {
      @Override
      public List<FederatedUser> loadAll() {
        if ( reading[ 0 ] ) {
          reading[ 0 ] = false;
          // recorded after the repository was listed, before the list is taken over
          store[ 0 ].record( "erin", List.of( "Authenticated" ), "ms", "sub-e", "t", "o", null );
          store[ 0 ].record( "new", List.of( "Authenticated" ), "ms", "sub-n", "t", "n", null );
        }
        return List.of( old );
      }

      @Override
      public void save( FederatedUser user ) {
      }

      @Override
      public void delete( String name ) {
      }
    };
    store[ 0 ] = new FederatedUserStore( slow, null, true, clock );
    assertTrue( store[ 0 ].knows( "erin" ) );
    reading[ 0 ] = true;
    assertTrue( store[ 0 ].refresh() );
    assertEquals( "o", store[ 0 ].user( "erin" ).getOid() );
    assertTrue( store[ 0 ].knows( "new" ) );
  }

  @Test
  public void removeForgetsTheUser() {
    FederatedUserStore store = store( true );
    store.record( "alice", List.of( "Authenticated" ), "kc", "sub-" + "alice", null );
    assertTrue( store.remove( "alice" ) );
    assertFalse( store.knows( "alice" ) );
    assertFalse( repo.saved.containsKey( "alice" ) );
    assertFalse( store.remove( "alice" ) );
  }

  @Test
  public void turnedOffItRemembersNobody() {
    FederatedUserStore store = store( false );
    store.record( "alice", List.of( "Authenticated" ), "kc", "sub-" + "alice", null );
    assertFalse( store.knows( "alice" ) );
    assertEquals( List.of(), store.allUsers() );
    assertTrue( repo.saved.isEmpty() );
    assertEquals( 0, repo.loads );
  }

  @Test
  public void interimFileIsImportedOnce() throws Exception {
    Path legacy = folder.getRoot().toPath().resolve( "federated-users.properties" );
    Files.writeString( legacy, String.join( "\n",
      "alice.roles=Business Analyst|Authenticated", "alice.idp=keycloak", "alice.sub=a-1", "alice.email=a@example.test",
      "alice.last-sign-in=2026-12-06T23:00:00Z", "carol.roles=Administrator|Authenticated", "carol.idp=keycloak" ) );
    repo.saved.put( "carol", new FederatedUser( "carol", List.of( "Authenticated" ), "kc", "sub-1", null, null ) );

    FederatedUserStore store = new FederatedUserStore( repo, legacy, true, clock );
    assertEquals( List.of( "Business Analyst", "Authenticated" ), store.rolesFor( "alice" ) );
    assertEquals( "a@example.test", repo.saved.get( "alice" ).getEmail() );
    assertEquals( "a-1", store.binding( "alice" ).sub );
    assertEquals( "keycloak", store.binding( "alice" ).idp );
    assertEquals( Instant.parse( "2026-12-06T23:00:00Z" ), repo.saved.get( "alice" ).getLastSignIn() );
    assertEquals( "the repository wins over the file", List.of( "Authenticated" ), store.rolesFor( "carol" ) );
    assertFalse( Files.exists( legacy ) );
    assertTrue( Files.exists( legacy.resolveSibling( "federated-users.properties.imported" ) ) );
  }

  @Test
  public void federatedUsersCannotSignInWithAPassword() {
    FederatedUserStore store = store( true );
    store.record( "alice", List.of( "Authenticated" ), "kc", "sub-" + "alice", null );
    FederatedUserDetailsService users = new FederatedUserDetailsService( store );
    UserDetails alice = users.loadUserByUsername( "alice" );
    assertTrue( alice.getPassword().startsWith( "{sso-no-password}" ) );

    // Worst case: a provider that compares passwords as plain text (the JDBC provider does).
    DaoAuthenticationProvider form = new DaoAuthenticationProvider( users );
    form.setPasswordEncoder( NoOpPasswordEncoder.getInstance() );
    for ( String password : List.of( "", "alice-idp-password", "{sso-no-password}" ) ) {
      try {
        form.authenticate( new UsernamePasswordAuthenticationToken( "alice", password ) );
        fail( "password sign-in must fail for a federated user" );
      } catch ( BadCredentialsException expected ) {
        // refused
      }
    }
    // The value is random per start-up, never stored: another start-up has another one.
    assertNotEquals( alice.getPassword(),
      new FederatedUserDetailsService( store ).loadUserByUsername( "alice" ).getPassword() );
    assertTrue( alice.getPassword().length() > 64 );
  }

  @Test( expected = UsernameNotFoundException.class )
  public void unknownUsersAreNotFound() {
    new FederatedUserDetailsService( store( true ) ).loadUserByUsername( "bob" );
  }

  @Test
  public void aSecondInterimFileIsImportedBesideTheFirstCopy() throws Exception {
    Path legacy = folder.getRoot().toPath().resolve( "federated-users.properties" );
    Files.writeString( legacy.resolveSibling( "federated-users.properties.imported" ), "old" );
    Files.writeString( legacy, "bob.roles=Authenticated\nbob.idp=kc" );
    FederatedUserStore store = new FederatedUserStore( repo, legacy, true, clock );
    assertTrue( store.knows( "bob" ) );
    assertFalse( Files.exists( legacy ) );
    assertEquals( "old", Files.readString( legacy.resolveSibling( "federated-users.properties.imported" ) ) );
  }

  /** A clock the test moves forward. */
  static final class MutableClock extends Clock {
    private Instant now = Instant.parse( "2026-12-07T12:00:00Z" );

    void advance( Duration d ) {
      now = now.plus( d );
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone( java.time.ZoneId zone ) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
