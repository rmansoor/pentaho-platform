/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.reporting.pending;

import org.junit.Before;
import org.junit.Test;
import org.pentaho.helix.engines.reporting.ReportInfo;
import org.pentaho.helix.engines.reporting.ReportingService;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import com.crosswalkdata.platform.security.tokens.SystemRunner;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CWBA-877: the list of reports that wait for their title (PendingReportInfo), on a small in-memory repository.
 */
public class PendingReportInfoTest {

  private static final String ADMINS = "Administrator";
  private static final String REPO_ADMIN = "pentahoRepoAdmin";

  private IUnifiedRepository repo;
  private final Map<String, RepositoryFile> byPath = new HashMap<>();
  private final Map<Serializable, RepositoryFile> byId = new HashMap<>();
  private final Map<Serializable, byte[]> content = new HashMap<>();
  /** The files of each folder, by the folder's path. */
  private final Map<String, List<RepositoryFile>> children = new HashMap<>();
  private RepositoryFileAcl folderAcl;
  /** /etc's ACL: owned by the repository's admin user, as the tenant manager makes it. */
  private RepositoryFileAcl etcAcl = new RepositoryFileAcl.Builder( REPO_ADMIN ).entriesInheriting( false ).build();
  private int systemRuns;
  private PendingReportInfo pending;

  /** What the writer was asked to write: report name, title, description. */
  private final List<String> written = new ArrayList<>();
  private final PendingReportInfo.Writer writer = ( report, title, description ) ->
    written.add( report.getName() + "|" + title + "|" + description );

  @Before
  public void setUp() {
    repo = mock( IUnifiedRepository.class );
    when( repo.getFile( anyString() ) ).thenAnswer( i -> byPath.get( i.<String>getArgument( 0 ) ) );
    when( repo.getFileById( any() ) ).thenAnswer( i -> byId.get( i.<Serializable>getArgument( 0 ) ) );
    when( repo.createFolder( any(), any( RepositoryFile.class ), any( RepositoryFileAcl.class ), any() ) )
      .thenAnswer( i -> {
        folderAcl = i.getArgument( 2 );
        return add( parentPath( i.getArgument( 0 ) ), i.<RepositoryFile>getArgument( 1 ).getName(), true );
      } );
    when( repo.createFile( any(), any( RepositoryFile.class ), any( SimpleRepositoryFileData.class ), any() ) )
      .thenAnswer( i -> add( parentPath( i.getArgument( 0 ) ), i.<RepositoryFile>getArgument( 1 ).getName(), false ) );
    when( repo.getChildren( any( Serializable.class ) ) ).thenAnswer( i ->
      new ArrayList<>( children.getOrDefault( parentPath( i.getArgument( 0 ) ), List.of() ) ) );
    org.mockito.Mockito.doAnswer( i -> {
      RepositoryFile gone = byId.remove( i.<Serializable>getArgument( 0 ) );
      if ( gone != null ) {
        byPath.remove( gone.getPath() );
        children.values().forEach( list -> list.remove( gone ) );
      }
      return null;
    } ).when( repo ).deleteFile( any( Serializable.class ), eq( true ), any() );
    when( repo.getDataForRead( any(), eq( SimpleRepositoryFileData.class ) ) ).thenAnswer( i -> {
      byte[] bytes = content.getOrDefault( i.<Serializable>getArgument( 0 ), new byte[ 0 ] );
      return new SimpleRepositoryFileData( new ByteArrayInputStream( bytes ), "UTF-8", "application/zip" );
    } );
    RepositoryFile etc = add( "", "etc", true );
    when( repo.getAcl( etc.getId() ) ).thenAnswer( i -> etcAcl );
    SystemRunner system = new SystemRunner() {
      @Override
      public <T> T run( Callable<T> work ) throws Exception {
        systemRuns++;
        return work.call();
      }
    };
    pending = new PendingReportInfo( () -> repo, system, () -> ADMINS );
  }

  private String parentPath( Serializable id ) {
    return byId.get( id ).getPath();
  }

  private RepositoryFile add( String parent, String name, boolean folder ) {
    RepositoryFile f = new RepositoryFile.Builder( UUID.randomUUID().toString(), name ).folder( folder )
      .path( parent + "/" + name ).build();
    byPath.put( f.getPath(), f );
    byId.put( f.getId(), f );
    children.computeIfAbsent( parent, k -> new ArrayList<>() ).add( f );
    return f;
  }

  /** A report in /public with the given content. */
  private RepositoryFile report( String name, String text ) {
    RepositoryFile f = add( "/public", name, false );
    content.put( f.getId(), text.getBytes() );
    return f;
  }

  private ReportingService service( String title, String description ) throws Exception {
    ReportingService service = mock( ReportingService.class );
    when( service.describe( any( InputStream.class ) ) ).thenReturn( new ReportInfo( title, description, null, null, null ) );
    return service;
  }

  private List<String> entries() {
    RepositoryFile folder = byPath.get( PendingReportInfo.FOLDER );
    List<String> names = new ArrayList<>();
    if ( folder != null ) {
      repo.getChildren( folder.getId() ).forEach( f -> names.add( f.getName() ) );
    }
    return names;
  }

  @Test
  public void recordMakesAnAdministratorOnlyFolderAndAnEntryNamedByTheFileId() throws Exception {
    RepositoryFile sales = report( "sales.prpt", "x" );

    pending.record( sales.getId().toString() );

    RepositoryFile folder = byPath.get( PendingReportInfo.FOLDER );
    assertNotNull( folder );
    assertTrue( folder.isFolder() );
    assertFalse( "nobody else inherits access to the list", folderAcl.isEntriesInheriting() );
    assertEquals( "owned like /etc, by the repository's admin user, not by a role name",
      new RepositoryFileSid( REPO_ADMIN, RepositoryFileSid.Type.USER ), folderAcl.getOwner() );
    assertEquals( 1, folderAcl.getAces().size() );
    assertEquals( new RepositoryFileSid( ADMINS, RepositoryFileSid.Type.ROLE ), folderAcl.getAces().get( 0 ).getSid() );
    assertEquals( java.util.EnumSet.of( RepositoryFilePermission.ALL ), folderAcl.getAces().get( 0 ).getPermissions() );
    assertEquals( List.of( sales.getId().toString() ), entries() );
    assertTrue( "as the system user", systemRuns > 0 );
  }

  @Test
  public void aReportThatIsAlreadyNotedIsNotNotedTwice() throws Exception {
    RepositoryFile sales = report( "sales.prpt", "x" );
    pending.record( sales.getId().toString() );
    pending.record( sales.getId().toString() );
    assertEquals( 1, entries().size() );
    verify( repo, org.mockito.Mockito.times( 1 ) )
      .createFile( any(), any( RepositoryFile.class ), any( SimpleRepositoryFileData.class ), any() );
    verify( repo, org.mockito.Mockito.times( 1 ) )
      .createFolder( any(), any( RepositoryFile.class ), any( RepositoryFileAcl.class ), any() );
  }

  @Test
  public void withoutAnOwnerOfEtcTheListIsNotMade() {
    RepositoryFile sales = report( "sales.prpt", "x" );
    etcAcl = null;
    IllegalStateException e = assertThrows( IllegalStateException.class, () -> pending.record( sales.getId().toString() ) );
    assertTrue( e.getMessage(), e.getMessage().contains( "/etc has no owner" ) );
    assertNull( "no folder with a made-up owner", byPath.get( PendingReportInfo.FOLDER ) );
  }

  @Test
  public void recordRefusesAnythingButAFileId() {
    assertThrows( IllegalArgumentException.class, () -> pending.record( "../../etc/passwd" ) );
    assertThrows( IllegalArgumentException.class, () -> pending.record( null ) );
    assertNull( byPath.get( PendingReportInfo.FOLDER ) );
  }

  @Test
  public void processWritesTheTitleAndDescriptionAndDeletesTheEntry() throws Exception {
    RepositoryFile sales = report( "sales.prpt", "bytes" );
    pending.record( sales.getId().toString() );

    PendingReportInfo.Result result = pending.process( service( "Sales", "By region" ), writer, 1000 );

    assertEquals( List.of( "sales.prpt|Sales|By region" ), written );
    assertEquals( new PendingReportInfo.Result( 1, 0, 0 ), result );
    assertEquals( "as it is logged", "1 read, 0 dropped, 0 still pending", result.toString() );
    assertTrue( "the entry is gone", entries().isEmpty() );
    assertNotNull( "the report is not", byPath.get( "/public/sales.prpt" ) );
  }

  @Test
  public void aReportWithoutTitleOrDescriptionWritesNothingAndIsNotReadAgain() throws Exception {
    RepositoryFile plain = report( "plain.prpt", "bytes" );
    pending.record( plain.getId().toString() );

    PendingReportInfo.Result first = pending.process( service( "  ", null ), writer, 1000 );
    PendingReportInfo.Result second = pending.process( service( "Late", null ), writer, 1000 );

    assertTrue( written.isEmpty() );
    assertEquals( new PendingReportInfo.Result( 1, 0, 0 ), first );
    assertEquals( new PendingReportInfo.Result( 0, 0, 0 ), second );
  }

  @Test
  public void anEntryThatIsNotAFileIdIsDroppedAndNoFileIsTouched() throws Exception {
    RepositoryFile folder = add( "/etc", "helix-report-info-pending", true );
    add( folder.getPath(), "../../public/sales.prpt", false );
    add( folder.getPath(), "not-an-id", false );
    RepositoryFile sales = report( "sales.prpt", "x" );

    PendingReportInfo.Result result = pending.process( service( "T", "D" ), writer, 1000 );

    assertEquals( new PendingReportInfo.Result( 0, 2, 0 ), result );
    assertTrue( written.isEmpty() );
    verify( repo, never() ).getFileById( eq( "not-an-id" ) );
    verify( repo, never() ).getFileById( eq( "../../public/sales.prpt" ) );
    verify( repo, never() ).getDataForRead( eq( sales.getId() ), any() );
    assertTrue( entries().isEmpty() );
    assertNotNull( byPath.get( "/public/sales.prpt" ) );
  }

  @Test
  public void anEntryForAFileThatIsNotAPrptOrIsGoneIsDropped() throws Exception {
    RepositoryFile notes = add( "/public", "notes.txt", false );
    RepositoryFile folderInPublic = add( "/public", "reports.prpt", true );
    pending.record( notes.getId().toString() );
    pending.record( folderInPublic.getId().toString() );
    pending.record( UUID.randomUUID().toString() ); // no such file

    PendingReportInfo.Result result = pending.process( service( "T", "D" ), writer, 1000 );

    assertEquals( new PendingReportInfo.Result( 0, 3, 0 ), result );
    assertTrue( written.isEmpty() );
    verify( repo, never() ).getDataForRead( eq( notes.getId() ), any() );
    assertTrue( entries().isEmpty() );
  }

  @Test
  public void aReportThatCantBeReadIsDroppedAndTheOthersAreStillRead() throws Exception {
    RepositoryFile bad = report( "bad.prpt", "bad" );
    RepositoryFile good = report( "good.prpt", "good" );
    pending.record( bad.getId().toString() );
    pending.record( good.getId().toString() );
    ReportingService service = mock( ReportingService.class );
    when( service.describe( any( InputStream.class ) ) ).thenAnswer( i -> {
      String text = new String( i.<InputStream>getArgument( 0 ).readAllBytes() );
      if ( text.equals( "bad" ) ) {
        throw new org.pentaho.helix.engines.reporting.ReportingException( 400, "Not a report" );
      }
      return new ReportInfo( "Good", null, null, null, null );
    } );

    PendingReportInfo.Result result = pending.process( service, writer, 1000 );

    assertEquals( new PendingReportInfo.Result( 1, 1, 0 ), result );
    assertEquals( List.of( "good.prpt|Good|null" ), written );
    assertTrue( "both entries are gone: one try each", entries().isEmpty() );
  }

  @Test
  public void aWriterThatFailsDropsTheEntryToo() throws Exception {
    RepositoryFile sales = report( "sales.prpt", "x" );
    pending.record( sales.getId().toString() );

    PendingReportInfo.Result result = pending.process( service( "T", "D" ), ( r, t, d ) -> {
      throw new java.io.IOException( "repository is read-only" );
    }, 1000 );

    assertEquals( new PendingReportInfo.Result( 0, 1, 0 ), result );
    assertTrue( entries().isEmpty() );
  }

  @Test
  public void atMostTheLimitIsReadAtOneStartAndTheRestWaits() throws Exception {
    for ( int i = 0; i < 5; i++ ) {
      pending.record( report( "r" + i + ".prpt", "x" ).getId().toString() );
    }
    ReportingService service = service( "T", "D" );

    PendingReportInfo.Result first = pending.process( service, writer, 3 );
    assertEquals( new PendingReportInfo.Result( 3, 0, 2 ), first );
    assertEquals( "3 read, 0 dropped, 2 still pending", first.toString() );
    assertEquals( 2, entries().size() );

    PendingReportInfo.Result second = pending.process( service, writer, 3 );
    assertEquals( new PendingReportInfo.Result( 2, 0, 0 ), second );
    assertEquals( 5, written.size() );
    assertTrue( entries().isEmpty() );
  }

  @Test
  public void withoutAListThereIsNothingToDo() throws Exception {
    assertEquals( new PendingReportInfo.Result( 0, 0, 0 ), pending.process( service( "T", "D" ), writer, 1000 ) );
    assertNull( "processing doesn't make the folder", byPath.get( PendingReportInfo.FOLDER ) );
  }
}
