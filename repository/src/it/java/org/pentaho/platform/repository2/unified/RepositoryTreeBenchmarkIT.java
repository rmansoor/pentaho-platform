/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.repository2.unified.IRepositoryVersionManager;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileTree;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.repository2.ClientRepositoryPaths;
import org.pentaho.platform.repository2.unified.jcr.JcrRepositoryFileUtils;
import org.pentaho.platform.repository2.unified.webservices.RepositoryFileAdapter;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;

/**
 * Times the folder-tree calls the user console makes, on a generated repository, as a non-admin user. Opt-in, so it
 * stays out of normal builds:
 *
 * <pre>
 * mvn -o -pl api,repository verify -DrunITs -DfailIfNoTests=false -Dit.test=RepositoryTreeBenchmarkIT \
 *     -Drepo.bench=true [-Drepo.bench.folders=10 -Drepo.bench.subfolders=10 -Drepo.bench.files=20 -Drepo.bench.runs=7]
 * </pre>
 *
 * Each result prints as one <code>REPO-BENCH</code> line: the operation, the objects in the repository, the nodes
 * returned (to check two builds return the same tree), and the median and best of the timed runs.
 */
@RunWith( SpringJUnit4ClassRunner.class )
@SuppressWarnings( "nls" )
public class RepositoryTreeBenchmarkIT extends DefaultUnifiedRepositoryBase {

  private static final int WARMUP_RUNS = 2;

  public RepositoryTreeBenchmarkIT() throws Exception {
    super();
  }

  @Override
  @Before
  public void setUp() throws Exception {
    super.initialize( Boolean.TRUE );
    IRepositoryVersionManager versionManager = mock( IRepositoryVersionManager.class );
    when( versionManager.isVersioningEnabled( anyString() ) ).thenReturn( false );
    when( versionManager.isVersionCommentEnabled( anyString() ) ).thenReturn( false );
    JcrRepositoryFileUtils.setRepositoryVersionManager( versionManager );
  }

  @Test
  public void benchmarkTreeCalls() throws Exception {
    if ( !Boolean.getBoolean( "repo.bench" ) ) {
      return; // opt-in with -Drepo.bench=true (this runner reports an assumption as a failure)
    }
    if ( Boolean.getBoolean( "repo.bench.skipTree" ) ) {
      return; // an assumption here is reported as a failure by this runner
    }
    final int folders = Integer.getInteger( "repo.bench.folders", 10 );
    final int subfolders = Integer.getInteger( "repo.bench.subfolders", 10 );
    final int files = Integer.getInteger( "repo.bench.files", 20 );
    final int runs = Integer.getInteger( "repo.bench.runs", 7 );

    loginAsSysTenantAdmin();
    ITenant tenantAcme =
      tenantManager.createTenant( systemTenant, TENANT_ID_ACME, tenantAdminRoleName, tenantAuthenticatedRoleName,
        ANONYMOUS_ROLE_NAME );
    userRoleDao.createUser( tenantAcme, USERNAME_ADMIN, PASSWORD, "", new String[] { tenantAdminRoleName } );
    login( USERNAME_ADMIN, tenantAcme, new String[] { tenantAdminRoleName, tenantAuthenticatedRoleName } );
    userRoleDao.createUser( tenantAcme, USERNAME_SUZY, PASSWORD, "", null );
    login( USERNAME_SUZY, tenantAcme, new String[] { tenantAuthenticatedRoleName } );

    final RepositoryFile home =
      repo.getFile( ClientRepositoryPaths.getUserHomeFolderPath( PentahoSessionHolder.getSession().getName() ) );

    long start = System.nanoTime();
    RepositoryFile leaf = null;
    final List<RepositoryFile> leaves = new ArrayList<>();
    for ( int f = 0; f < folders; f++ ) {
      RepositoryFile top = folder( home, "dept-" + f );
      for ( int s = 0; s < subfolders; s++ ) {
        leaf = folder( top, "team-" + s );
        leaves.add( leaf );
        for ( int i = 0; i < files; i++ ) {
          // a mix of report types, so the "*.prpt" filter matches a share of the files
          file( leaf, "report-" + i + ( i % 4 == 0 ? ".prpt" : ".xanalyzer" ) );
        }
      }
    }
    final int objects = folders + folders * subfolders + folders * subfolders * files;
    System.out.printf( "REPO-BENCH setup objects=%d seconds=%.1f%n", objects, ( System.nanoTime() - start ) / 1e9 );

    final String homePath = home.getPath();
    final RepositoryFile leafFolder = leaf;
    time( "tree depth=-1 (classic console)", objects, runs,
      () -> count( repo.getTree( new RepositoryRequest( homePath, false, -1, null ) ) ) );
    time( "tree depth=-1 filter=*.prpt", objects, runs,
      () -> count( repo.getTree( new RepositoryRequest( homePath, false, -1, "*.prpt" ) ) ) );
    time( "tree depth=-1 filter=*|FOLDERS", objects, runs,
      () -> count( repo.getTree( new RepositoryRequest( homePath, false, -1, "*|FOLDERS" ) ) ) );
    time( "tree depth=1 (browse perspective)", objects, runs,
      () -> count( repo.getTree( new RepositoryRequest( homePath, false, 1, null ) ) ) );
    time( "children of one leaf folder", objects, runs,
      () -> repo.getChildren( new RepositoryRequest( leafFolder.getId().toString(), false, 1, null ) ).size() );
    // what the REST /children call adds on top: one DTO per child, built before it sorts and returns them
    time( "children of one leaf folder + REST DTOs", objects, runs, () -> {
      List<RepositoryFile> children =
        repo.getChildren( new RepositoryRequest( leafFolder.getId().toString(), false, 1, null ) );
      int n = 0;
      for ( RepositoryFile child : children ) {
        if ( RepositoryFileAdapter.toFileDto( child, null, false ) != null ) {
          n++;
        }
      }
      return n;
    } );
    // the paged REST call (offset=0&limit=200): sort every child by locale title, convert only the page
    time( "children of one leaf folder, first page of 200 as REST DTOs", objects, runs, () -> {
      List<RepositoryFile> children = new ArrayList<>(
        repo.getChildren( new RepositoryRequest( leafFolder.getId().toString(), false, 1, null ) ) );
      Collator collator = Collator.getInstance( Locale.ENGLISH );
      collator.setStrength( Collator.PRIMARY );
      children.sort( ( a, b ) -> collator.compare( a.getTitle(), b.getTitle() ) );
      int n = 0;
      for ( RepositoryFile child : children.subList( 0, Math.min( 200, children.size() ) ) ) {
        if ( RepositoryFileAdapter.toFileDto( child, null, false ) != null ) {
          n++;
        }
      }
      return n;
    } );

    // the same page with foldersFirst=true (CWBA-171): one more stable sort of every child before the page is cut
    time( "children of one leaf folder, first page of 200 folders first as REST DTOs", objects, runs, () -> {
      List<RepositoryFile> children = new ArrayList<>(
        repo.getChildren( new RepositoryRequest( leafFolder.getId().toString(), false, 1, null ) ) );
      Collator collator = Collator.getInstance( Locale.ENGLISH );
      collator.setStrength( Collator.PRIMARY );
      children.sort( ( a, b ) -> collator.compare( a.getTitle(), b.getTitle() ) );
      children.sort( java.util.Comparator.comparing( child -> !child.isFolder() ) );
      int n = 0;
      for ( RepositoryFile child : children.subList( 0, Math.min( 200, children.size() ) ) ) {
        if ( RepositoryFileAdapter.toFileDto( child, null, false ) != null ) {
          n++;
        }
      }
      return n;
    } );

    // reads right after a write (review of #20): on Oak a save refreshes the session, which empties its per-snapshot
    // access caches, so these show reads without the benefit of a warm cache
    final RepositoryFile saved = repo.getChildren(
      new RepositoryRequest( leafFolder.getId().toString(), false, 1, null ) ).get( 0 );
    time( "children of one leaf folder + REST DTOs, after a write", objects, runs, () -> save( saved ), () -> {
      int n = 0;
      for ( RepositoryFile child : repo.getChildren(
        new RepositoryRequest( leafFolder.getId().toString(), false, 1, null ) ) ) {
        if ( RepositoryFileAdapter.toFileDto( child, null, false ) != null ) {
          n++;
        }
      }
      return n;
    } );
    time( "tree depth=1 (browse perspective), after a write", objects, runs, () -> save( saved ),
      () -> count( repo.getTree( new RepositoryRequest( homePath, false, 1, null ) ) ) );
    // the browse-and-save pattern of the user console: open a folder (children as REST DTOs), open a file (read its
    // content), save it; twenty times, across different folders
    time( "browse and save: 20 x (children as REST DTOs, read a file, save it)", objects, runs, () -> {
      int n = 0;
      for ( int i = 0; i < 20; i++ ) {
        RepositoryFile folder = leaves.get( ( i * 7 ) % leaves.size() );
        List<RepositoryFile> children =
          repo.getChildren( new RepositoryRequest( folder.getId().toString(), false, 1, null ) );
        for ( RepositoryFile child : children ) {
          if ( RepositoryFileAdapter.toFileDto( child, null, false ) != null ) {
            n++;
          }
        }
        RepositoryFile file = children.get( i % children.size() );
        repo.getDataForRead( file.getId(), SimpleRepositoryFileData.class ).getInputStream();
        save( file );
      }
      return n;
    } );
  }

  /** A save of new content to an existing file (a write: on Oak a commit, which refreshes the session). */
  private int save( RepositoryFile file ) {
    SimpleRepositoryFileData content = new SimpleRepositoryFileData(
      new ByteArrayInputStream( Long.toString( System.nanoTime() ).getBytes( StandardCharsets.UTF_8 ) ), "UTF-8",
      "text/plain" );
    repo.updateFile( file, content, null );
    return 0;
  }

  /**
   * Times the calls that run Lucene queries with a path constraint, which is what Jackrabbit's
   * <code>initializeHierarchyCache</code> setting affects: the filtered trash lookup (descendant of the user's trash
   * folder) and user and role lookups (Jackrabbit's user manager queries below the users and groups folders). Each is
   * timed warm and again right after a write, which makes Jackrabbit open a new index reader.
   */
  @Test
  public void benchmarkIndexQueries() throws Exception {
    if ( !Boolean.getBoolean( "repo.bench" ) ) {
      return; // opt-in with -Drepo.bench=true (this runner reports an assumption as a failure)
    }
    final int folders = Integer.getInteger( "repo.bench.folders", 10 );
    final int subfolders = Integer.getInteger( "repo.bench.subfolders", 10 );
    final int files = Integer.getInteger( "repo.bench.files", 20 );
    final int users = Integer.getInteger( "repo.bench.users", 200 );
    final int runs = Integer.getInteger( "repo.bench.runs", 7 );

    loginAsSysTenantAdmin();
    ITenant tenantAcme =
      tenantManager.createTenant( systemTenant, TENANT_ID_ACME, tenantAdminRoleName, tenantAuthenticatedRoleName,
        ANONYMOUS_ROLE_NAME );
    userRoleDao.createUser( tenantAcme, USERNAME_ADMIN, PASSWORD, "", new String[] { tenantAdminRoleName } );
    login( USERNAME_ADMIN, tenantAcme, new String[] { tenantAdminRoleName, tenantAuthenticatedRoleName } );

    long start = System.nanoTime();
    final List<String> userNames = new ArrayList<>();
    for ( int u = 0; u < users; u++ ) {
      String name = "user-" + u;
      userRoleDao.createUser( tenantAcme, name, PASSWORD, "", null );
      userNames.add( name );
    }
    for ( int r = 0; r < 10; r++ ) {
      userRoleDao.createRole( tenantAcme, "role-" + r, "",
        userNames.subList( r * users / 10, ( r + 1 ) * users / 10 ).toArray( new String[ 0 ] ) );
    }
    userRoleDao.createUser( tenantAcme, USERNAME_SUZY, PASSWORD, "", null );
    login( USERNAME_SUZY, tenantAcme, new String[] { tenantAuthenticatedRoleName } );

    final RepositoryFile home =
      repo.getFile( ClientRepositoryPaths.getUserHomeFolderPath( PentahoSessionHolder.getSession().getName() ) );
    RepositoryFile leaf = null;
    for ( int f = 0; f < folders; f++ ) {
      RepositoryFile top = folder( home, "dept-" + f );
      for ( int s = 0; s < subfolders; s++ ) {
        leaf = folder( top, "team-" + s );
        for ( int i = 0; i < files; i++ ) {
          RepositoryFile file = file( leaf, "report-" + i + ( i % 4 == 0 ? ".prpt" : ".xanalyzer" ) );
          // trash a tenth of the files, so the trash holds deletions from every folder
          if ( i % 10 == 0 ) {
            repo.deleteFile( file.getId(), null );
          }
        }
      }
    }
    final int objects = folders + folders * subfolders + folders * subfolders * files + users;
    System.out.printf( "REPO-BENCH setup objects=%d seconds=%.1f%n", objects, ( System.nanoTime() - start ) / 1e9 );

    final String leafPath = leaf.getPath();
    final RepositoryFile scratch = folder( home, "scratch" );
    final int[] writes = { 0 };
    Runnable write = () -> file( scratch, "w-" + writes[ 0 ]++ );

    Supplier<Integer> trashQuery = () -> repo.getDeletedFiles( leafPath, "*.prpt" ).size();
    Supplier<Integer> trashAll = () -> repo.getDeletedFiles().size();
    Supplier<Integer> userLookup = () -> {
      int n = 0;
      for ( int u = 0; u < users; u += Math.max( 1, users / 20 ) ) {
        if ( userRoleDao.getUser( tenantAcme, userNames.get( u ) ) != null ) {
          n++;
        }
      }
      return n;
    };
    Supplier<Integer> rolesOfUser = () -> userRoleDao.getUserRoles( tenantAcme, userNames.get( users / 2 ) ).size();
    Supplier<Integer> roleMembers = () -> userRoleDao.getRoleMembers( tenantAcme, "role-3" ).size();

    time( "trash: filtered lookup (index query)", objects, runs, trashQuery );
    timeAfterWrite( "trash: filtered lookup, after a write", objects, runs, write, trashQuery );
    time( "trash: whole trash (no query)", objects, runs, trashAll );
    time( "users: 20 lookups by name", objects, runs, userLookup );
    timeAfterWrite( "users: 20 lookups by name, after a write", objects, runs, write, userLookup );
    time( "users: roles of one user", objects, runs, rolesOfUser );
    timeAfterWrite( "users: roles of one user, after a write", objects, runs, write, rolesOfUser );
    time( "users: members of one role", objects, runs, roleMembers );
  }

  /** Like {@link #time}, but makes a repository write (untimed) before each timed call. */
  private void timeAfterWrite( String operation, int objects, int runs, Runnable write, Supplier<Integer> call ) {
    time( operation, objects, runs, () -> {
      write.run();
      return 0;
    }, call );
  }

  private void time( String operation, int objects, int runs, Supplier<Integer> call ) {
    time( operation, objects, runs, () -> 0, call );
  }

  private void time( String operation, int objects, int runs, Supplier<Integer> before, Supplier<Integer> call ) {
    int nodes = 0;
    for ( int i = 0; i < WARMUP_RUNS; i++ ) {
      before.get();
      nodes = call.get();
    }
    long[] millis = new long[ runs ];
    for ( int i = 0; i < runs; i++ ) {
      before.get();
      long t0 = System.nanoTime();
      nodes = call.get();
      millis[ i ] = ( System.nanoTime() - t0 ) / 1_000_000;
    }
    Arrays.sort( millis );
    System.out.printf( "REPO-BENCH op=\"%s\" objects=%d nodes=%d medianMs=%d bestMs=%d%n", operation, objects, nodes,
      millis[ runs / 2 ], millis[ 0 ] );
  }

  private static int count( RepositoryFileTree tree ) {
    if ( tree == null ) {
      return 0;
    }
    int n = 1;
    List<RepositoryFileTree> children = tree.getChildren() == null ? new ArrayList<>() : tree.getChildren();
    for ( RepositoryFileTree child : children ) {
      n += count( child );
    }
    return n;
  }

  private RepositoryFile folder( RepositoryFile parent, String name ) {
    return repo.createFolder( parent.getId(), new RepositoryFile.Builder( name ).folder( true ).build(), null, null );
  }

  private RepositoryFile file( RepositoryFile parent, String name ) {
    SimpleRepositoryFileData content = new SimpleRepositoryFileData(
      new ByteArrayInputStream( "x".getBytes( StandardCharsets.UTF_8 ) ), "UTF-8", "text/plain" );
    return repo.createFile( parent.getId(), new RepositoryFile.Builder( name ).build(), content, null );
  }
}
