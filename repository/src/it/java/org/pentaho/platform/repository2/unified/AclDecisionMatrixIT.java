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

  /** The raw input behind the table: stored ACLs and session principals, for engine-level tests (repository-oak). */
  static final String FIXTURE = "acl-decision-fixture.txt";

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

    List<String> fixture = new ArrayList<>();
    Map<String, String> decisions = new TreeMap<>();
    for ( Map.Entry<String, String[]> u : users.entrySet() ) {
      login( u.getKey(), acme, u.getValue() );
      // the fixture (Jackrabbit 2 specific: it reads the session's subject) is only needed when recording
      if ( Boolean.getBoolean( "acl.matrix.write" ) ) {
        fixture.add( sessionPrincipals( u.getKey() ) );
      }
      fixture.add( "LOGICAL " + u.getKey() + " "
        + String.join( ",", new java.util.TreeSet<>( roleBindingDao.getBoundLogicalRoleNames( Arrays.asList(
          u.getValue() ) ) ) ) );
      if ( fixture.stream().noneMatch( l -> l.startsWith( "TENANT " ) ) ) {
        fixture.add( "TENANT " + pathConversionHelper.relToAbs( "/" ) );
      }
      for ( String path : paths ) {
        StringBuilder row = new StringBuilder();
        for ( RepositoryFilePermission p : PERMISSIONS ) {
          row.append( p.name() ).append( '=' ).append( repo.hasAccess( path, EnumSet.of( p ) ) ? 'Y' : 'N' )
            .append( ' ' );
        }
        row.append( "GET=" ).append( repo.getFile( path ) != null ? 'Y' : 'N' );
        row.append( " OPS=" ).append( operations( path ) );
        row.append( " PRIVS=" ).append( privileges( path ) );
        decisions.put( String.format( "%-40s %-8s", path, u.getKey() ), row.toString() );
      }
    }
    if ( Boolean.getBoolean( "acl.matrix.write" ) ) {
      // absolute paths depend on the session's tenant: convert while an acme user is logged in
      Map<String, String> absolute = new LinkedHashMap<>();
      for ( String rel : paths ) {
        absolute.put( rel, pathConversionHelper.relToAbs( rel ) );
      }
      loginAsRepositoryAdmin();
      fixture.addAll( storedAcls( absolute ) );
      writeFixture( fixture );
    }
    compareWithGolden( decisions );
  }

  /**
   * What JCR lets the session do here (Session.hasPermission, which applies the engine's own rules, parent folder
   * included, and changes nothing): read the node, set a property on it, add a child to it, remove it.
   */
  private String operations( String relPath ) {
    return (String) jcrTemplate.execute( session -> {
      String abs = org.pentaho.platform.repository2.unified.jcr.JcrStringHelper.pathEncode(
        pathConversionHelper.relToAbs( relPath ) );
      return "read:" + yn( session.hasPermission( abs, javax.jcr.Session.ACTION_READ ) )
        + ",set_property:" + yn( session.hasPermission( abs + "/opsProbe", javax.jcr.Session.ACTION_SET_PROPERTY ) )
        + ",add_node:" + yn( session.hasPermission( abs + "/opsProbe", javax.jcr.Session.ACTION_ADD_NODE ) )
        + ",remove:" + yn( session.hasPermission( abs, javax.jcr.Session.ACTION_REMOVE ) );
    } );
  }

  private static char yn( boolean b ) {
    return b ? 'Y' : 'N';
  }

  /**
   * The session's privileges on the node, as sorted leaf names: what the permissions above are made of, and what
   * decides operations that need a single privilege (adding a child needs only jcr:addChildNodes on the folder),
   * in Jackrabbit 2's terms. "-" if the session cannot see the node.
   */
  private String privileges( String relPath ) {
    return (String) jcrTemplate.execute( session -> {
      String abs = org.pentaho.platform.repository2.unified.jcr.JcrStringHelper.pathEncode(
        pathConversionHelper.relToAbs( relPath ) );
      // a node the session cannot see: "-" on every engine (Oak reports it as missing; Jackrabbit 2 still answered,
      // and what it allows there is in OPS)
      if ( !session.nodeExists( abs ) ) {
        return "-";
      }
      try {
        java.util.Set<String> leaves = new java.util.TreeSet<>();
        for ( javax.jcr.security.Privilege p : session.getAccessControlManager().getPrivileges( abs ) ) {
          addLeaves( p, leaves );
        }
        java.util.Set<String> jr2 = inJackrabbit2Terms( leaves );
        return jr2.isEmpty() ? "none" : String.join( ",", jr2 );
      } catch ( javax.jcr.PathNotFoundException e ) {
        return "-";
      }
    } );
  }

  /** Jackrabbit 2's leaf privileges (pho:aclManagement is part of jcr:all there). */
  private static final java.util.Set<String> JR2_LEAVES = new java.util.TreeSet<>( Arrays.asList( "jcr:read",
    "jcr:modifyProperties", "jcr:addChildNodes", "jcr:removeNode", "jcr:removeChildNodes", "jcr:readAccessControl",
    "jcr:modifyAccessControl", "jcr:lockManagement", "jcr:versionManagement", "jcr:nodeTypeManagement",
    "jcr:retentionManagement", "jcr:lifecycleManagement", "jcr:workspaceManagement",
    "jcr:nodeTypeDefinitionManagement", "jcr:namespaceManagement", "rep:privilegeManagement", "pho:aclManagement" ) );

  /**
   * Privileges in Jackrabbit 2's terms, so one table serves every engine: Oak splits jcr:read and
   * jcr:modifyProperties into rep:* parts and has privileges of its own in jcr:all. A no-op on Jackrabbit 2.
   */
  static java.util.Set<String> inJackrabbit2Terms( java.util.Set<String> leaves ) {
    java.util.Set<String> jr2 = new java.util.TreeSet<>();
    if ( leaves.contains( "rep:readNodes" ) && leaves.contains( "rep:readProperties" ) ) {
      jr2.add( "jcr:read" );
    }
    if ( leaves.containsAll( Arrays.asList( "rep:addProperties", "rep:alterProperties", "rep:removeProperties" ) ) ) {
      jr2.add( "jcr:modifyProperties" );
    }
    for ( String leaf : leaves ) {
      if ( JR2_LEAVES.contains( leaf ) ) {
        jr2.add( leaf );
      }
    }
    return jr2;
  }

  private static void addLeaves( javax.jcr.security.Privilege p, java.util.Set<String> leaves ) {
    if ( p.isAggregate() ) {
      for ( javax.jcr.security.Privilege child : p.getDeclaredAggregatePrivileges() ) {
        addLeaves( child, leaves );
      }
    } else {
      leaves.add( p.getName() );
    }
  }

  /** USER line: the user, the user principal of their JCR session, then its other principals (roles, everyone). */
  private String sessionPrincipals( String user ) {
    return (String) jcrTemplate.execute( session -> {
      String userPrincipal = null;
      List<String> groups = new ArrayList<>();
      for ( java.security.Principal pr : unwrap( session ).getSubject().getPrincipals() ) {
        if ( userPrincipal == null && pr.getName().equals( session.getUserID() ) ) {
          userPrincipal = pr.getName();
        } else {
          groups.add( pr.getName() );
        }
      }
      java.util.Collections.sort( groups );
      return "USER " + user + " " + userPrincipal + " " + String.join( ",", groups );
    } );
  }

  private static org.apache.jackrabbit.core.SessionImpl unwrap( javax.jcr.Session session ) {
    if ( session instanceof org.apache.jackrabbit.core.SessionImpl ) {
      return (org.apache.jackrabbit.core.SessionImpl) session;
    }
    return (org.apache.jackrabbit.core.SessionImpl) ( (org.pentaho.platform.repository2.unified.jcr.sejcr.CredentialsStrategySessionFactory
      .LogoutSuppressingInvocationHandler) java.lang.reflect.Proxy.getInvocationHandler( session ) ).getTargetSession();
  }

  /** MAP, ACL/ACE and OWNER lines for each checked path and all its ancestors, read as the repository admin. */
  private List<String> storedAcls( Map<String, String> paths ) {
    return (List<String>) testJcrTemplate.execute( session -> {
      List<String> lines = new ArrayList<>();
      java.util.Set<String> done = new java.util.TreeSet<>();
      java.util.Set<String> owners = new java.util.TreeSet<>();
      for ( Map.Entry<String, String> path : paths.entrySet() ) {
        String abs = path.getValue();
        lines.add( "MAP " + path.getKey() + " " + abs );
        for ( String p = abs; ; p = p.lastIndexOf( '/' ) <= 0 ? "/" : p.substring( 0, p.lastIndexOf( '/' ) ) ) {
          if ( done.add( p ) ) {
            javax.jcr.Node node = session.getNode( p );
            if ( node.hasNode( "rep:policy" ) ) {
              lines.add( "ACL " + p );
              javax.jcr.NodeIterator aces = node.getNode( "rep:policy" ).getNodes();
              while ( aces.hasNext() ) {
                javax.jcr.Node ace = aces.nextNode();
                List<String> privs = new ArrayList<>();
                for ( javax.jcr.Value v : ace.getProperty( "rep:privileges" ).getValues() ) {
                  privs.add( v.getString() );
                }
                String principal = ace.getProperty( "rep:principalName" ).getString();
                lines.add( "ACE " + ( ace.isNodeType( "rep:DenyACE" ) ? "deny" : "allow" ) + " " + principal + " "
                  + String.join( ",", privs ) );
                if ( principal.startsWith( "org.pentaho.jcr:" ) ) {
                  owners.add( org.pentaho.platform.repository.RepositoryFilenameUtils.unescape(
                    principal.split( ":" )[ 1 ] ) );
                }
              }
            }
          }
          if ( "/".equals( p ) ) {
            break;
          }
        }
      }
      org.apache.jackrabbit.api.security.principal.PrincipalManager pm =
        unwrap( session ).getPrincipalManager();
      for ( String owner : owners ) {
        lines.add( "OWNER " + owner + " " + pm.hasPrincipal( owner ) );
      }
      return lines;
    } );
  }

  private static void writeFixture( List<String> fixture ) throws Exception {
    List<String> lines = new ArrayList<>();
    lines.add( "# Input behind acl-decision-matrix.txt (AclDecisionMatrixIT, CWBA-120): session principals," );
    lines.add( "# stored ACLs (metadata entry first) of every checked node and its ancestors, and whether owners exist." );
    lines.addAll( fixture );
    Files.write( new File( "src/it/resources/" + FIXTURE ).toPath(), lines, StandardCharsets.UTF_8 );
    System.out.println( "ACL-MATRIX wrote " + fixture.size() + " fixture lines" );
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
      lines.add( "# path user READ WRITE DELETE ACL_MANAGEMENT, whether getFile returns the file, what JCR allows" );
      lines.add( "# (read, set a property, add a child, remove), then the leaf privileges held (- if not visible)." );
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
