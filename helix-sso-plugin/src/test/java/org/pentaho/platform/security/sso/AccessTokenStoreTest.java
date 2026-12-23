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

import org.pentaho.platform.security.tokens.AccessToken;
import org.pentaho.platform.security.tokens.AccessTokenStore;
import org.junit.Test;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AccessTokenStoreTest {

  private final InMemoryTokens repo = new InMemoryTokens();
  private final FederatedUserStoreTest.MutableClock clock = new FederatedUserStoreTest.MutableClock();
  private final AccessTokenStore store = new AccessTokenStore( repo, clock, new SecureRandom() );

  @Test
  public void everyTokenHasAnExpiry() {
    org.junit.Assert.assertThrows( IllegalArgumentException.class, () -> store.create( "alice", "Spoon", null ) );
    assertTrue( repo.saved.isEmpty() );
  }

  @Test
  public void aTokenIsShownOnceAndStoredOnlyAsAHash() throws Exception {
    AccessTokenStore.Created created = store.create( "alice", "Spoon", Duration.ofDays( 90 ) );
    assertTrue( created.secret.matches( "hlx_[A-Za-z0-9_-]{43}" ) );
    AccessToken stored = repo.saved.get( created.token.getId() );
    assertEquals( AccessTokenStore.hash( created.secret ), stored.getHash() );
    assertFalse( stored.toString().contains( created.secret ) );
    assertEquals( clock.instant().plus( Duration.ofDays( 90 ) ), stored.getExpires() );
    assertNotEquals( created.secret, store.create( "alice", "Kitchen", Duration.ofDays( 1 ) ).secret );
  }

  @Test
  public void onlyItsOwnerCanUseATokenUntilItExpires() throws Exception {
    String secret = store.create( "alice", "Spoon", Duration.ofDays( 1 ) ).secret;
    assertNotNull( store.authenticate( "alice", secret ) );
    assertNull( "someone else's token", store.authenticate( "carol", secret ) );
    assertNull( "not token-shaped", store.authenticate( "alice", "alice-password" ) );
    assertNull( "unknown token", store.authenticate( "alice", "hlx_nope" ) );
    clock.advance( Duration.ofDays( 1 ) );
    assertNull( "expired", store.authenticate( "alice", secret ) );
  }

  @Test
  public void revokedTokensStopWorkingAtOnce() throws Exception {
    AccessTokenStore.Created created = store.create( "alice", "Spoon", Duration.ofDays( 30 ) );
    assertTrue( store.revoke( created.token.getId() ) );
    assertNull( store.authenticate( "alice", created.secret ) );
    assertTrue( repo.saved.isEmpty() );
    assertFalse( store.revoke( created.token.getId() ) );
  }

  @Test
  public void aTokenMadeOnAnotherServerIsFoundOnFirstUse() throws Exception {
    store.tokensOf( "alice" ); // loaded
    AccessTokenStore other = new AccessTokenStore( repo, clock, new SecureRandom() );
    String secret = other.create( "alice", "Pan", Duration.ofDays( 30 ) ).secret;
    clock.advance( AccessTokenStore.RELOAD_ON_MISS_AFTER );
    assertNotNull( store.authenticate( "alice", secret ) );
  }

  @Test
  public void aTokenRevokedOnAnotherServerStopsWithinTheReloadInterval() throws Exception {
    AccessTokenStore.Created created = store.create( "alice", "Pan", Duration.ofDays( 30 ) );
    assertNotNull( store.authenticate( "alice", created.secret ) );
    repo.saved.clear(); // revoked elsewhere
    clock.advance( AccessTokenStore.RELOAD_EVERY );
    assertNull( store.authenticate( "alice", created.secret ) );
  }

  @Test
  public void lastUseIsWrittenAtMostHourly() throws Exception {
    String secret = store.create( "alice", "Spoon", Duration.ofDays( 30 ) ).secret;
    int afterCreate = repo.saves;
    store.authenticate( "alice", secret );
    store.authenticate( "alice", secret );
    clock.advance( Duration.ofMinutes( 30 ) );
    store.authenticate( "alice", secret );
    assertEquals( afterCreate + 1, repo.saves );
    clock.advance( Duration.ofMinutes( 31 ) );
    assertNotNull( store.authenticate( "alice", secret ).getLastUsed() );
    assertEquals( afterCreate + 2, repo.saves );
  }

  @Test
  public void listsAndRevokingEverythingOfAUser() throws Exception {
    store.create( "alice", "one", Duration.ofDays( 1 ) );
    clock.advance( Duration.ofSeconds( 1 ) );
    store.create( "alice", "two", Duration.ofDays( 1 ) );
    store.create( "carol", "three", Duration.ofDays( 1 ) );
    assertEquals( List.of( "two", "one" ), store.tokensOf( "alice" ).stream().map( AccessToken::getName ).toList() );
    assertEquals( 3, store.all().size() );
    assertEquals( 2, store.revokeAllOf( "alice" ) );
    assertEquals( List.of( "three" ), store.all().stream().map( AccessToken::getName ).toList() );
  }
}
