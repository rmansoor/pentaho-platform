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

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.apache.commons.io.IOUtils;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.repository2.unified.IRepositoryVersionManager;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.data.sample.SampleRepositoryFileData;
import org.pentaho.platform.repository2.ClientRepositoryPaths;
import org.pentaho.platform.repository2.unified.jcr.JcrRepositoryFileUtils;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;

/**
 * The repository's access decisions as a fixed table (CWBA-120): for each user, path and permission, whether
 * {@code hasAccess} allows it, plus whether {@code getFile} returns the file at all. The table in
 * {@value #GOLDEN} is the target for the Oak authorization port: every backend must produce it exactly.
 * <p>
 * The tree covers what Pentaho's ACL provider decides on: ACEs for a user and for a role, inheriting and
 * non-inheriting ACLs, inheritance through two levels, an owner who has no ACE, a folder only its owner may use, and
 * home folders (magic ACEs). Users: a tenant admin, two plain users, and a user in an extra role.
 * <p>
 * To record a new table after an intended change: {@code -Dacl.matrix.write=true}, then review the diff before
 * committing it.
 */
@RunWith( SpringJUnit4ClassRunner.class )
@SuppressWarnings( "nls" )
public class AclDecisionMatrixIT extends DefaultUnifiedRepositoryBase {

  static final String GOLDEN = "acl-decision-matrix.txt";

  private static final String USERNAME_PAT_ROLE = "editors";

  private static final RepositoryFilePermission[] PERMISSIONS = { RepositoryFilePermission.READ,
    RepositoryFilePermission.WRITE, RepositoryFilePermission.DELETE, RepositoryFilePermission.ACL_MANAGEMENT };

  public AclDecisionMatrixIT() throws Exception {
    super();
  }

  @Override
  @Before
  public void setUp() throws Exception {
    super.setUp();
    IRepositoryVersionManager versionManager = mock( IRepositoryVersionManager.class );
    when( versionManager.isVersioningEnabled( anyString() ) ).thenReturn( false );
    when( versionManager.isVersionCommentEnabled( anyString() ) ).thenReturn( false );
    JcrRepositoryFileUtils.setRepositoryVersionManager( versionManager );
  }

  @Test
  public void decisionsMatchTheRecordedTable() throws Exception {
    loginAsSysTenantAdmin();
    ITenant acme =
      tenantManager.createTenant( systemTenant, TENANT_ID_ACME, tenantAdminRoleName, tenantAuthenticatedRoleName,
        ANONYMOUS_ROLE_NAME );
    userRoleDao.createUser( acme, USERNAME_ADMIN, PASSWORD, "", new String[] { tenantAdminRoleName } );

    // the users, and the roles each logs in with
    Map<String, String[]> users = new LinkedHashMap<>();
    users.put( USERNAME_ADMIN, new String[] { tenantAdminRoleName, tenantAuthenticatedRoleName } );
    users.put( USERNAME_SUZY, new String[] { tenantAuthenticatedRoleName } );
    users.put( USERNAME_TIFFANY, new String[] { tenantAuthenticatedRoleName } );
    users.put( USERNAME_PAT, new String[] { tenantAuthenticatedRoleName, USERNAME_PAT_ROLE } );

    login( USERNAME_ADMIN, acme, users.get( USERNAME_ADMIN ) );
    for ( String user : Arrays.asList( USERNAME_SUZY, USERNAME_TIFFANY, USERNAME_PAT ) ) {
      userRoleDao.createUser( acme, user, PASSWORD, "", new String[] { tenantAuthenticatedRoleName } );
    }
    userRoleDao.createRole( acme, USERNAME_PAT_ROLE, "", new String[] { USERNAME_PAT } );
    // home folders are created at first login
    for ( Map.Entry<String, String[]> u : users.entrySet() ) {
      login( u.getKey(), acme, u.getValue() );
    }

    List<String> paths = buildTree( acme );

    Map<String, String> decisions = new TreeMap<>();
    for ( Map.Entry<String, String[]> u : users.entrySet() ) {
      login( u.getKey(), acme, u.getValue() );
      for ( String path : paths ) {
        StringBuilder row = new StringBuilder();
        for ( RepositoryFilePermission p : PERMISSIONS ) {
          row.append( p.name() ).append( '=' ).append( repo.hasAccess( path, EnumSet.of( p ) ) ? 'Y' : 'N' )
            .append( ' ' );
        }
        row.append( "GET=" ).append( repo.getFile( path ) != null ? 'Y' : 'N' );
        decisions.put( String.format( "%-40s %-8s", path, u.getKey() ), row.toString() );
      }
    }
    compareWithGolden( decisions );
  }

  /**
   * Builds the tree as the tenant admin and returns the paths to check, in a fixed order.
   *
   * <pre>
   * /public/matrix               not inheriting: owner admin; editors READ+WRITE; suzy READ
   *   inherit.sample             inherits
   *   own.sample                 not inheriting: owner tiffany; editors READ
   *   sub/                       inherits
   *     deep.sample              inherits through sub
   *   locked/                    not inheriting: owner admin, no ACEs
   *     secret.sample            inherits
   * /home/tiffany/private.sample created by tiffany in her home
   * </pre>
   */
  private List<String> buildTree( ITenant acme ) throws Exception {
    String publicPath = ClientRepositoryPaths.getPublicFolderPath();
    String matrixPath = publicPath + "/matrix";

    login( USERNAME_ADMIN, acme, new String[] { tenantAdminRoleName, tenantAuthenticatedRoleName } );
    RepositoryFileSid adminSid = user( acme, USERNAME_ADMIN );
    RepositoryFileSid editors = new RepositoryFileSid( roleNameUtils.getPrincipleId( acme, USERNAME_PAT_ROLE ),
      RepositoryFileSid.Type.ROLE );

    RepositoryFile matrix = repo.createFolder( repo.getFile( publicPath ).getId(),
      new RepositoryFile.Builder( "matrix" ).folder( true ).build(),
      new RepositoryFileAcl.Builder( adminSid ).entriesInheriting( false )
        .ace( editors, RepositoryFilePermission.READ, RepositoryFilePermission.WRITE )
        .ace( user( acme, USERNAME_SUZY ), RepositoryFilePermission.READ ).build(), null );
    createSampleFile( matrixPath, "inherit.sample", "x", true, 1 );
    repo.createFile( matrix.getId(), new RepositoryFile.Builder( "own.sample" ).build(), sample(),
      new RepositoryFileAcl.Builder( user( acme, USERNAME_TIFFANY ) ).entriesInheriting( false )
        .ace( editors, RepositoryFilePermission.READ ).build(), null );
    RepositoryFile sub =
      repo.createFolder( matrix.getId(), new RepositoryFile.Builder( "sub" ).folder( true ).build(), null );
    createSampleFile( sub.getPath(), "deep.sample", "x", true, 1 );
    RepositoryFile locked = repo.createFolder( matrix.getId(),
      new RepositoryFile.Builder( "locked" ).folder( true ).build(),
      new RepositoryFileAcl.Builder( adminSid ).entriesInheriting( false ).build(), null );
    createSampleFile( locked.getPath(), "secret.sample", "x", true, 1 );

    login( USERNAME_TIFFANY, acme, new String[] { tenantAuthenticatedRoleName } );
    String tiffanyHome = ClientRepositoryPaths.getUserHomeFolderPath( USERNAME_TIFFANY );
    createSampleFile( tiffanyHome, "private.sample", "x", true, 1 );

    List<String> paths = new ArrayList<>();
    paths.add( publicPath );
    paths.add( matrixPath );
    paths.add( matrixPath + "/inherit.sample" );
    paths.add( matrixPath + "/own.sample" );
    paths.add( matrixPath + "/sub" );
    paths.add( matrixPath + "/sub/deep.sample" );
    paths.add( matrixPath + "/locked" );
    paths.add( matrixPath + "/locked/secret.sample" );
    paths.add( ClientRepositoryPaths.getHomeFolderPath() );
    paths.add( ClientRepositoryPaths.getUserHomeFolderPath( USERNAME_SUZY ) );
    paths.add( tiffanyHome );
    paths.add( tiffanyHome + "/private.sample" );
    return paths;
  }

  private RepositoryFileSid user( ITenant tenant, String name ) {
    return new RepositoryFileSid( userNameUtils.getPrincipleId( tenant, name ), RepositoryFileSid.Type.USER );
  }

  private static SampleRepositoryFileData sample() {
    return new SampleRepositoryFileData( "x", true, 1 );
  }

  private void compareWithGolden( Map<String, String> decisions ) throws Exception {
    List<String> actual = new ArrayList<>();
    decisions.forEach( ( key, row ) -> actual.add( key + " " + row ) );

    if ( Boolean.getBoolean( "acl.matrix.write" ) ) {
      // failsafe runs in the module directory
      File golden = new File( "src/it/resources/" + GOLDEN );
      List<String> lines = new ArrayList<>();
      lines.add( "# Access decisions every repository backend must reproduce (AclDecisionMatrixIT, CWBA-120)." );
      lines.add( "# path user READ WRITE DELETE ACL_MANAGEMENT, then whether getFile returns the file." );
      lines.addAll( actual );
      Files.write( golden.toPath(), lines, StandardCharsets.UTF_8 );
      System.out.println( "ACL-MATRIX wrote " + actual.size() + " rows to " + golden.getAbsolutePath() );
      return;
    }

    List<String> expected = new ArrayList<>();
    try ( InputStream in = getClass().getResourceAsStream( "/" + GOLDEN ) ) {
      assertTrue( "missing " + GOLDEN + "; record it with -Dacl.matrix.write=true", in != null );
      for ( String line : IOUtils.readLines( in, StandardCharsets.UTF_8 ) ) {
        if ( !line.startsWith( "#" ) && !line.trim().isEmpty() ) {
          expected.add( line );
        }
      }
    }
    List<String> diffs = new ArrayList<>();
    for ( String line : expected ) {
      if ( !actual.contains( line ) ) {
        diffs.add( "- " + line );
      }
    }
    for ( String line : actual ) {
      if ( !expected.contains( line ) ) {
        diffs.add( "+ " + line );
      }
    }
    if ( !diffs.isEmpty() ) {
      fail( "access decisions differ from " + GOLDEN + " (- expected, + actual):\n" + String.join( "\n", diffs ) );
    }
  }
}
