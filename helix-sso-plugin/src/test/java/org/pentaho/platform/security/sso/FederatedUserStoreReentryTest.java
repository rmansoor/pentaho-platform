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

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.engine.core.system.SystemSessions;

import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The store's first read runs as the system user, and making that identity asks the platform for the system user's
 * roles, which reach the store again. That must not read again (it never ended: a start-up failure).
 */
public class FederatedUserStoreReentryTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  @After
  public void clearSession() {
    PentahoSessionHolder.removeSession();
  }

  /** Reads like the repository does: as the system, whose roles are asked of the platform first. */
  private static final class AsSystemPersistence extends InMemoryPersistence {
    Callable<List<String>> systemRoleLookup;
    int depth;
    int deepest;

    private <T> T asSystem( Callable<T> work ) throws Exception {
      depth++;
      deepest = Math.max( deepest, depth );
      IPentahoSession before = PentahoSessionHolder.getSession();
      try {
        StandaloneSession system = new StandaloneSession( "admin" );
        system.setAuthenticated( "admin" );
        PentahoSessionHolder.setSession( SystemSessions.mark( system ) );
        systemRoleLookup.call(); // SecurityHelper.runAsSystem -> createAuthentication -> getRolesForUser
        return work.call();
      } finally {
        PentahoSessionHolder.setSession( before );
        depth--;
      }
    }

    @Override
    public List<FederatedUser> loadAll() {
      try {
        return asSystem( super::loadAll );
      } catch ( RuntimeException | Error e ) {
        throw e;
      } catch ( Exception e ) {
        throw new IllegalStateException( e );
      }
    }

    @Override
    public FederatedUser load( String name ) {
      try {
        return asSystem( () -> super.load( name ) );
      } catch ( RuntimeException | Error e ) {
        throw e;
      } catch ( Exception e ) {
        throw new IllegalStateException( e );
      }
    }
  }

  private FederatedUserStore store( InMemoryPersistence repo ) {
    return new FederatedUserStore( repo, folder.getRoot().toPath().resolve( "none.properties" ), true,
      new FederatedUserStoreTest.MutableClock() );
  }

  @Test
  public void aRoleLookupFromWithinTheFirstReadDoesNotReadAgain() {
    // the store asked directly (no system-session check in front of it): the store itself must not recurse
    AsSystemPersistence repo = new AsSystemPersistence();
    repo.saved.put( "alice", new FederatedUser( "alice", List.of( "Report Author" ), "kc", "sub-a", null, null ) );
    FederatedUserStore store = store( repo );
    repo.systemRoleLookup = () -> store.rolesFor( "admin" );

    assertEquals( List.of( "Report Author" ), store.rolesFor( "alice" ) );
    assertEquals( "one read of every user", 1, repo.loads );
    assertTrue( "no nested read, deepest " + repo.deepest, repo.deepest <= 2 );
    // the first read finished: later questions are answered from memory
    assertEquals( List.of( "Report Author" ), store.rolesFor( "alice" ) );
    assertEquals( 1, repo.loads );
  }

  @Test
  public void runAsSystemThroughTheRoleServiceDoesNotReachTheStore() {
    AsSystemPersistence repo = new AsSystemPersistence();
    repo.saved.put( "alice", new FederatedUser( "alice", List.of( "Report Author" ), "kc", "sub-a", null, null ) );
    FederatedUserStore store = store( repo );
    FederatedUserRoleListService service = new FederatedUserRoleListService( store );
    repo.systemRoleLookup = () -> service.getRolesForUser( null, "admin" );

    // the first question comes from the system identity being made (start-up): no read is needed for it
    StandaloneSession system = new StandaloneSession( "admin" );
    PentahoSessionHolder.setSession( SystemSessions.mark( system ) );
    assertEquals( List.of(), service.getRolesForUser( null, "admin" ) );
    assertEquals( 0, repo.loads );

    // a real federated user still gets the roles from the first read, which happens once
    PentahoSessionHolder.setSession( new StandaloneSession( "someone" ) );
    assertEquals( List.of( "Report Author" ), service.getRolesForUser( null, "alice" ) );
    assertEquals( 1, repo.loads );
    assertEquals( 1, repo.deepest );
    assertEquals( List.of( "alice" ), service.getAllUsers() );
  }

  @Test
  public void aFederatedUserNamedLikeTheSystemKeepsTheirRolesOutsideTheSystemSession() {
    InMemoryPersistence repo = new InMemoryPersistence();
    repo.saved.put( "admin", new FederatedUser( "admin", List.of( "Report Author" ), "kc", "sub-x", null, null ) );
    FederatedUserRoleListService service = new FederatedUserRoleListService( store( repo ) );
    PentahoSessionHolder.setSession( new StandaloneSession( "admin" ) );
    assertEquals( List.of( "Report Author" ), service.getRolesForUser( null, "admin" ) );
  }
}
