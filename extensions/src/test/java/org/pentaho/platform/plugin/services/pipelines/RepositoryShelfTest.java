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
package org.pentaho.platform.plugin.services.pipelines;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.security.tokens.RecordSeal;
import org.pentaho.platform.security.tokens.SystemRunner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/** CWBA-607: failure-mail recipients kept in the repository, so every server of a cluster has them. */
public class RepositoryShelfTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String LINEAGE = "L1";

  private final FakeRepository files = new FakeRepository();
  private final List<String> asSystem = new ArrayList<>();
  private final SystemRunner system = new SystemRunner() {
    @Override
    public <T> T run( Callable<T> work ) throws Exception {
      asSystem.add( "system" );
      return work.call();
    }
  };
  private final RecordSeal seal = new RecordSeal( () -> new byte[ 32 ] );

  private ScheduledRunRecipients server( RecordSeal key ) {
    return new ScheduledRunRecipients( new RepositoryShelf( () -> files.repo, system, key ), null, () -> true, () -> null );
  }

  private static Map<String, Object> to( String address ) {
    return Map.of( "_SCH_EMAIL_TO", address );
  }

  @Test
  public void anotherServerFindsTheRecipientsAndDeletesThemAtTheEnd() {
    ScheduledRunRecipients one = server( seal );
    ScheduledRunRecipients two = server( seal );
    String reference = one.keep( to( "ann@example.com" ) );
    assertNotNull( reference );

    assertEquals( Map.of( "_SCH_EMAIL_TO", "ann@example.com" ), two.now( reference, LINEAGE ) );
    RepositoryFile file = files.byPath.get( RepositoryShelf.FOLDER + "/recipients-" + reference );
    assertNotNull( file );
    assertTrue( file.isHidden() );
    assertFalse( "no versions keep old addresses", file.isVersioned() );
    assertTrue( files.byPath.get( "/etc/pipelines" ).isHidden() );
    assertTrue( "read and written as the system", !asSystem.isEmpty() );

    two.delete( reference );
    assertNull( files.byPath.get( RepositoryShelf.FOLDER + "/recipients-" + reference ) );
    assertEquals( Map.of(), one.now( reference, LINEAGE ) );
  }

  @Test
  public void serversWritingAtTheSameTimeDontUndoEachOther() throws Exception {
    RepositoryShelf a = new RepositoryShelf( () -> files.repo, system, seal );
    RepositoryShelf b = new RepositoryShelf( () -> files.repo, system, seal );
    ObjectNode readByA = a.read();
    ObjectNode readByB = b.read();
    ObjectNode afterA = readByA.deepCopy();
    afterA.putObject( "11111111-1111-4111-8111-111111111111" ).put( "at", Instant.now().toString() ).put( "_SCH_EMAIL_TO", "a@example.com" );
    ObjectNode afterB = readByB.deepCopy();
    afterB.putObject( "22222222-2222-4222-8222-222222222222" ).put( "at", Instant.now().toString() ).put( "_SCH_EMAIL_TO", "b@example.com" );
    a.write( readByA, afterA );
    b.write( readByB, afterB );

    assertEquals( 2, a.read().size() );
  }

  @Test
  public void aRecordWithoutThisServersSealOrUnderAnotherNameIsIgnored() throws Exception {
    String reference = server( seal ).keep( to( "ann@example.com" ) );
    ScheduledRunRecipients otherKey = server( new RecordSeal( () -> new byte[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16,
      17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32 } ) );
    assertEquals( "only the administrators get it", Map.of(), otherKey.now( reference, LINEAGE ) );

    // a sealed record copied under another reference is not that reference's
    String other = "33333333-3333-4333-8333-333333333333";
    String path = RepositoryShelf.FOLDER + "/recipients-" + reference;
    files.copy( path, RepositoryShelf.FOLDER + "/recipients-" + other );
    assertEquals( Map.of(), server( seal ).now( other, LINEAGE ) );

    // planted without a seal
    DataNode planted = new DataNode( RepositoryShelf.NODE );
    planted.setProperty( "reference", other );
    planted.setProperty( "at", Instant.now().toString() );
    planted.setProperty( "_SCH_EMAIL_TO", "mallory@example.com" );
    files.put( RepositoryShelf.FOLDER + "/recipients-" + other, new NodeRepositoryFileData( planted ) );
    assertEquals( Map.of(), server( seal ).now( other, LINEAGE ) );
    assertEquals( Map.of( "_SCH_EMAIL_TO", "ann@example.com" ), server( seal ).now( reference, LINEAGE ) );
  }

  @Test
  public void theFileOfEarlierVersionsIsMovedIntoTheRepositoryAtStartUp() throws Exception {
    Path legacy = tmp.getRoot().toPath().resolve( "system/pipelines/failure-email-recipients.json" );
    Files.createDirectories( legacy.getParent() );
    String reference = "44444444-4444-4444-8444-444444444444";
    Files.writeString( legacy, "{\"" + reference + "\":{\"at\":\"" + Instant.now() + "\",\"_SCH_EMAIL_TO\":\"ann@example.com\"}}" );
    ScheduledRunRecipients recipients = new ScheduledRunRecipients( new RepositoryShelf( () -> files.repo, system, seal ),
      new ScheduledRunRecipients.FileShelf( () -> legacy ), () -> true, () -> null );

    recipients.deleteOld();

    assertFalse( Files.exists( legacy ) );
    assertEquals( Map.of( "_SCH_EMAIL_TO", "ann@example.com" ), server( seal ).now( reference, LINEAGE ) );
  }

  @Test
  public void withoutTheRepositoryOnlyTheAdministratorsGetTheEmail() {
    ScheduledRunRecipients down = new ScheduledRunRecipients( new RepositoryShelf( () -> null, system, seal ), null, () -> true, () -> null );
    assertNull( down.keep( to( "ann@example.com" ) ) );
    assertEquals( Map.of(), down.now( "55555555-5555-4555-8555-555555555555", LINEAGE ) );
  }

  /** Files by path, with the calls the shelf makes. */
  private static final class FakeRepository {
    final Map<String, RepositoryFile> byPath = new TreeMap<>();
    final Map<String, NodeRepositoryFileData> data = new TreeMap<>();
    final IUnifiedRepository repo = mock( IUnifiedRepository.class );
    private int ids;

    FakeRepository() {
      put( "/etc", null, true );
      lenient().when( repo.getFile( anyString() ) ).thenAnswer( i -> byPath.get( (String) i.getArgument( 0 ) ) );
      lenient().when( repo.createFolder( any(), any(), any() ) ).thenAnswer( i -> {
        RepositoryFile parent = byId( i.getArgument( 0 ) );
        RepositoryFile f = i.getArgument( 1 );
        return add( parent.getPath() + "/" + f.getName(), new RepositoryFile.Builder( f ), null );
      } );
      lenient().when( repo.createFile( any(), any(), any( NodeRepositoryFileData.class ), any() ) ).thenAnswer( i -> {
        RepositoryFile parent = byId( i.getArgument( 0 ) );
        RepositoryFile f = i.getArgument( 1 );
        return add( parent.getPath() + "/" + f.getName(), new RepositoryFile.Builder( f ), i.getArgument( 2 ) );
      } );
      lenient().when( repo.updateFile( any(), any( NodeRepositoryFileData.class ), any() ) ).thenAnswer( i -> {
        RepositoryFile f = i.getArgument( 0 );
        data.put( f.getPath(), i.getArgument( 1 ) );
        return f;
      } );
      lenient().when( repo.getDataForRead( any(), eq( NodeRepositoryFileData.class ) ) )
        .thenAnswer( i -> data.get( byId( i.getArgument( 0 ) ).getPath() ) );
      lenient().when( repo.getChildren( any(), anyString(), any() ) ).thenAnswer( i -> {
        RepositoryFile parent = byId( i.getArgument( 0 ) );
        List<RepositoryFile> out = new ArrayList<>();
        for ( RepositoryFile f : byPath.values() ) {
          if ( f.getPath().startsWith( parent.getPath() + "/" ) && f.getPath().indexOf( '/', parent.getPath().length() + 1 ) < 0 ) {
            out.add( f );
          }
        }
        return out;
      } );
      org.mockito.Mockito.lenient().doAnswer( i -> {
        RepositoryFile f = byId( i.getArgument( 0 ) );
        byPath.remove( f.getPath() );
        data.remove( f.getPath() );
        return null;
      } ).when( repo ).deleteFile( any(), anyBoolean(), any() );
    }

    private RepositoryFile byId( Object id ) {
      return byPath.values().stream().filter( f -> f.getId().equals( id ) ).findFirst().orElseThrow();
    }

    private RepositoryFile add( String path, RepositoryFile.Builder b, NodeRepositoryFileData content ) {
      String name = path.substring( path.lastIndexOf( '/' ) + 1 );
      RepositoryFile f = b.id( "id-" + ( ++ids ) ).path( path ).name( name ).build();
      byPath.put( path, f );
      if ( content != null ) {
        data.put( path, content );
      }
      return f;
    }

    private void put( String path, NodeRepositoryFileData content, boolean folder ) {
      add( path, new RepositoryFile.Builder( path.substring( path.lastIndexOf( '/' ) + 1 ) ).folder( folder ).hidden( true ), content );
    }

    void put( String path, NodeRepositoryFileData content ) {
      if ( byPath.containsKey( path ) ) {
        data.put( path, content );
      } else {
        put( path, content, false );
      }
    }

    void copy( String from, String to ) {
      put( to, data.get( from ) );
    }
  }
}
