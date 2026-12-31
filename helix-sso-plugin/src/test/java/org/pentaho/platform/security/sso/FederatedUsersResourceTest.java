/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import com.crosswalkdata.platform.security.tokens.AccessTokenStore;
import jakarta.ws.rs.core.Response;
import org.junit.Test;

import java.time.Clock;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FederatedUsersResourceTest {

  private final FederatedUserStore store = new FederatedUserStore( new InMemoryPersistence(), null, true, Clock.systemUTC() );

  @Test
  public void adminsSeeTheSsoUsers() throws Exception {
    store.record( "alice", List.of( "Business Analyst", "Authenticated" ), "keycloak", "sub-a", "a@example.test" );
    Response response = new FederatedUsersResource( store, () -> true ).list();
    assertEquals( 200, response.getStatus() );
    String body = (String) response.getEntity();
    assertTrue( body, body.startsWith( "{\"enabled\":true,\"users\":[{\"name\":\"alice\",\"roles\":[\"Business Analyst\",\"Authenticated\"],\"idp\":\"keycloak\",\"email\":\"a@example.test\",\"lastSignIn\":\"" ) );
  }

  @Test
  public void adminsSeeTheEntraAccountANameIsBoundTo() throws Exception {
    store.record( "eva@contoso.com", List.of( "Authenticated" ), "ms", "sub-e", "72f988bf-86f1-41af-91ab-2d7cd011db47",
      "11111111-aaaa-4aaa-8aaa-000000000001", null );
    String body = (String) new FederatedUsersResource( store, () -> true ).list().getEntity();
    assertTrue( body, body.contains( "\"tenantId\":\"72f988bf-86f1-41af-91ab-2d7cd011db47\"" ) );
    assertTrue( body, body.contains( "\"objectId\":\"11111111-aaaa-4aaa-8aaa-000000000001\"" ) );
  }

  @Test
  public void othersAreRefused() throws Exception {
    store.record( "alice", List.of( "Authenticated" ), "keycloak", "sub-a", null );
    FederatedUsersResource resource = new FederatedUsersResource( store, () -> false );
    assertEquals( 403, resource.list().getStatus() );
    assertEquals( 403, resource.remove( "alice" ).getStatus() );
    assertTrue( store.knows( "alice" ) );
  }

  @Test
  public void removeForgetsAKnownUser() throws Exception {
    store.record( "alice", List.of( "Authenticated" ), "keycloak", "sub-a", null );
    FederatedUsersResource resource = new FederatedUsersResource( store, () -> true );
    assertEquals( 204, resource.remove( "alice" ).getStatus() );
    assertFalse( store.knows( "alice" ) );
    assertEquals( 404, resource.remove( "alice" ).getStatus() );
  }

  @Test
  public void removingAUserRevokesTheirTokens() throws Exception {
    store.record( "alice", List.of( "Authenticated" ), "keycloak", "sub-a", null );
    AccessTokenStore tokens = new AccessTokenStore( new InMemoryTokens(), new FederatedUserStoreTest.MutableClock(),
      new java.security.SecureRandom() );
    String secret = tokens.create( "alice", "Spoon", java.time.Duration.ofDays( 1 ) ).secret;
    FederatedUsersResource resource = new FederatedUsersResource( store, () -> true );
    resource.setAccessTokens( tokens );
    assertEquals( 204, resource.remove( "alice" ).getStatus() );
    assertEquals( List.of(), tokens.tokensOf( "alice" ) );
    org.junit.Assert.assertNull( tokens.authenticate( "alice", secret ) );
  }

  /** CWBA-836: removing an SSO user tells the account-change listeners, as a change made by the administrator. */
  @Test
  public void removingAUserTellsTheAccountChangeListeners() throws Exception {
    org.pentaho.platform.engine.security.UserAccountChanges.useCountFile(
      java.nio.file.Files.createTempDirectory( "account-changes" ).resolve( "count" ) );
    java.util.List<org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.AccountChange> heard =
      new java.util.concurrent.CopyOnWriteArrayList<>();
    org.pentaho.platform.api.engine.IPentahoObjectRegistration reg =
      org.pentaho.platform.engine.core.system.PentahoSystem.registerObject(
        (org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener) heard::add );
    org.pentaho.platform.engine.core.system.PentahoSessionHolder.setSession(
      new org.pentaho.platform.engine.core.system.StandaloneSession( "admin" ) );
    try {
      store.record( "alice", List.of( "Authenticated" ), "keycloak", "sub-a", null );
      FederatedUsersResource resource = new FederatedUsersResource( store, () -> true );
      assertEquals( 204, resource.remove( "alice" ).getStatus() );
      assertEquals( 1, heard.size() );
      assertEquals( "alice", heard.get( 0 ).getUser() );
      assertEquals( org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.Change.SSO_LINK,
        heard.get( 0 ).getChange() );
      assertEquals( "admin", heard.get( 0 ).getActor() );
      // refused and unknown removals tell nobody
      assertEquals( 404, resource.remove( "alice" ).getStatus() );
      assertEquals( 403, new FederatedUsersResource( store, () -> false ).remove( "alice" ).getStatus() );
      assertEquals( 1, heard.size() );
    } finally {
      reg.remove();
      org.pentaho.platform.engine.security.UserAccountChanges.useCountFile( null );
      org.pentaho.platform.engine.core.system.PentahoSessionHolder.removeSession();
    }
  }
}
