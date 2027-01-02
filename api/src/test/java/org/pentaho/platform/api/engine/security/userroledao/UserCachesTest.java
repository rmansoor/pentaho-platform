/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.engine.security.userroledao;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The server's user caches hear of account changes. */
class UserCachesTest {

  private final List<String> heard = new CopyOnWriteArrayList<>();

  private final UserCaches.Cache recorder = new UserCaches.Cache() {
    @Override
    public void forget( String user ) {
      heard.add( user );
    }

    @Override
    public void forgetAll() {
      heard.add( "*" );
    }
  };

  @AfterEach
  public void tearDown() {
    UserCaches.unregister( recorder );
  }

  @Test
  public void aRegisteredCacheHearsEachChange() {
    UserCaches.register( recorder );
    UserCaches.forget( "suzy" );
    UserCaches.forgetAll();
    UserCaches.forget( "" );
    UserCaches.forget( null );
    assertEquals( List.of( "suzy", "*" ), heard );
  }

  @Test
  public void anUnregisteredCacheHearsNothing() {
    UserCaches.register( recorder );
    UserCaches.unregister( recorder );
    UserCaches.forget( "suzy" );
    assertTrue( heard.isEmpty() );
  }

  @Test
  public void aCacheThatFailsToForgetOneUserIsCleared() {
    UserCaches.Cache failing = new UserCaches.Cache() {
      @Override
      public void forget( String user ) {
        throw new IllegalStateException( "broken" );
      }

      @Override
      public void forgetAll() {
        heard.add( "cleared" );
      }
    };
    UserCaches.register( failing );
    UserCaches.register( recorder );
    try {
      UserCaches.forget( "suzy" );
    } finally {
      UserCaches.unregister( failing );
    }
    assertEquals( List.of( "cleared", "suzy" ), heard );
  }

  @Test
  public void eachForgetMovesTheGeneration() {
    long g = UserCaches.generation();
    UserCaches.forget( "suzy" );
    long h = UserCaches.generation();
    assertNotEquals( g, h );
    UserCaches.forgetAll();
    assertNotEquals( h, UserCaches.generation() );
  }

  @Test
  public void namesMatchWithOrWithoutTheirTenant() {
    assertTrue( UserCaches.sameUser( "suzy", "suzy-/pentaho/tenant0" ) );
    assertTrue( UserCaches.sameUser( "suzy-/pentaho/tenant0", "suzy" ) );
    assertTrue( UserCaches.sameUser( "suzy", "suzy" ) );
    assertFalse( UserCaches.sameUser( "suzy", "pat" ) );
    assertFalse( UserCaches.sameUser( "suzy", "suzy2-/pentaho/tenant0" ) );
    assertFalse( UserCaches.sameUser( null, "suzy" ) );
  }
}
