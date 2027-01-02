/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener;
import org.pentaho.platform.api.engine.security.userroledao.UserCaches;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.AccountChange;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.Change;
import com.crosswalkdata.platform.access.MapBridge;
import com.crosswalkdata.platform.access.PlatformAccess;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** CWBA-836: the platform's saved count of account changes, for plugins that may have missed some. */
public class UserAccountChangesTest {
  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private Path file;
  private final List<AccountChange> heard = new CopyOnWriteArrayList<>();
  private MapBridge bridge;

  @Before
  public void setUp() {
    file = tmp.getRoot().toPath().resolve( "system" ).resolve( UserAccountChanges.COUNT_FILE );
    UserAccountChanges.useCountFile( file );
    bridge = new MapBridge().with( IUserAccountListener.class, (IUserAccountListener) heard::add );
    PlatformAccess.install( bridge );
  }

  @After
  public void tearDown() {
    PlatformAccess.reset();
    UserAccountChanges.useCountFile( null );
  }

  @Test
  public void aServerThatNeverCountedSaysSo() throws IOException {
    assertEquals( OptionalLong.empty(), UserAccountChanges.count() );
  }

  @Test
  public void eachChangeIsCountedAndSavedBeforeListenersHearIt() throws IOException {
    IUserAccountListener checksFile = c -> {
      try {
        assertEquals( c.getNumber(), Long.parseLong( Files.readString( file ).trim() ) );
      } catch ( IOException e ) {
        throw new AssertionError( e );
      }
    };
    bridge.with( IUserAccountListener.class, checksFile );
    UserAccountChanges.changed( "ana", Change.PASSWORD_SET );
    UserAccountChanges.changed( "bo", Change.ROLES_CHANGED );
    assertEquals( 1, heard.get( 0 ).getNumber() );
    assertEquals( 2, heard.get( 1 ).getNumber() );
    assertEquals( OptionalLong.of( 2 ), UserAccountChanges.count() );
    assertEquals( "2", Files.readString( file ).trim() );
  }

  @Test
  public void theCountGoesOnFromWhatIsSaved() throws IOException {
    Files.createDirectories( file.getParent() );
    Files.writeString( file, "41\n" );
    UserAccountChanges.useCountFile( file );
    UserAccountChanges.changed( "ana", Change.REMOVED );
    assertEquals( 42, heard.get( 0 ).getNumber() );
  }

  @Test
  public void theCountNeverGoesDown() throws IOException {
    UserAccountChanges.changed( "ana", Change.PASSWORD_SET );
    UserAccountChanges.changed( "ana", Change.PASSWORD_SET );
    UserAccountChanges.changed( "ana", Change.PASSWORD_SET );
    Files.writeString( file, "1\n" ); // set back by hand, or a restore
    assertEquals( OptionalLong.of( 3 ), UserAccountChanges.count() );
    UserAccountChanges.changed( "ana", Change.PASSWORD_SET );
    assertEquals( 4, heard.get( 3 ).getNumber() );
    assertEquals( "4", Files.readString( file ).trim() );
  }

  @Test
  public void anUnreadableCountIsAnErrorNotZero() throws IOException {
    Files.createDirectories( file.getParent() );
    Files.writeString( file, "not a number" );
    try {
      UserAccountChanges.count();
      fail( "an unreadable count must not read as a number" );
    } catch ( IOException expected ) {
      assertTrue( expected.getMessage().contains( UserAccountChanges.COUNT_FILE ) );
    }
    // the change still reaches listeners, without a number
    UserAccountChanges.changed( "ana", Change.PASSWORD_SET );
    assertEquals( 0, heard.get( 0 ).getNumber() );
    Files.writeString( file, "-5" );
    try {
      UserAccountChanges.count();
      fail( "a negative count is broken" );
    } catch ( IOException expected ) {
      // fine
    }
  }

  @Test
  public void savingLeavesNoTemporaryFiles() throws IOException {
    for ( int i = 0; i < 5; i++ ) {
      UserAccountChanges.changed( "ana", Change.ROLES_CHANGED );
    }
    try ( Stream<Path> all = Files.list( file.getParent() ) ) {
      assertEquals( List.of( file ), all.toList() );
    }
    assertEquals( "5\n", Files.readString( file, StandardCharsets.US_ASCII ) );
  }

  @Test
  public void parallelChangesGetDistinctNumbers() throws Exception {
    Thread[] ts = new Thread[ 8 ];
    for ( int i = 0; i < ts.length; i++ ) {
      ts[ i ] = new Thread( () -> {
        for ( int j = 0; j < 25; j++ ) {
          UserAccountChanges.changed( "ana", Change.ROLES_CHANGED );
        }
      } );
      ts[ i ].start();
    }
    for ( Thread t : ts ) {
      t.join( 20_000 );
    }
    assertEquals( 200, heard.stream().mapToLong( AccountChange::getNumber ).distinct().count() );
    assertEquals( OptionalLong.of( 200 ), UserAccountChanges.count() );
    assertFalse( heard.stream().anyMatch( c -> c.getNumber() == 0 ) );
  }

  @Test
  public void theUsersCachesForgetThemBeforeListenersHearOfTheChange() {
    List<String> order = new CopyOnWriteArrayList<>();
    UserCaches.Cache cache = new UserCaches.Cache() {
      @Override
      public void forget( String user ) {
        order.add( "forget " + user );
      }

      @Override
      public void forgetAll() {
        order.add( "forget all" );
      }
    };
    UserCaches.register( cache );
    bridge.with( IUserAccountListener.class, (IUserAccountListener) c -> order.add( "heard " + c.getUser() ) );
    try {
      UserAccountChanges.changed( "suzy", Change.ROLES_CHANGED );
    } finally {
      UserCaches.unregister( cache );
    }
    assertTrue( order.toString(), order.indexOf( "forget suzy" ) >= 0 );
    assertTrue( order.toString(), order.indexOf( "forget suzy" ) < order.indexOf( "heard suzy" ) );
  }
}
