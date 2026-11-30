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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security;

import static org.junit.Assert.fail;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import javax.jcr.Node;
import javax.jcr.PathNotFoundException;
import javax.jcr.Repository;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.jcr.security.AccessControlManager;
import javax.jcr.security.Privilege;

import org.apache.jackrabbit.api.JackrabbitSession;
import org.apache.jackrabbit.api.JackrabbitWorkspace;
import org.apache.jackrabbit.api.security.JackrabbitAccessControlList;
import org.apache.jackrabbit.api.security.user.Group;
import org.apache.jackrabbit.api.security.user.User;
import org.apache.jackrabbit.api.security.user.UserManager;
import org.apache.jackrabbit.commons.jackrabbit.authorization.AccessControlUtils;
import org.apache.jackrabbit.oak.Oak;
import org.apache.jackrabbit.oak.jcr.Jcr;
import org.apache.jackrabbit.oak.security.authentication.AuthenticationConfigurationImpl;
import org.apache.jackrabbit.oak.security.authentication.token.TokenConfigurationImpl;
import org.apache.jackrabbit.oak.security.internal.SecurityProviderBuilder;
import org.apache.jackrabbit.oak.security.principal.PrincipalConfigurationImpl;
import org.apache.jackrabbit.oak.security.privilege.PrivilegeConfigurationImpl;
import org.apache.jackrabbit.oak.security.user.UserConfigurationImpl;
import org.apache.jackrabbit.oak.spi.security.ConfigurationParameters;
import org.apache.jackrabbit.oak.spi.security.SecurityProvider;
import org.apache.jackrabbit.oak.spi.security.principal.PrincipalImpl;
import org.apache.jackrabbit.oak.spi.xml.ImportBehavior;
import org.apache.jackrabbit.oak.spi.xml.ProtectedItemImporter;
import org.junit.Test;

/**
 * The access decision matrix on a real Oak repository with {@link PentahoAuthorizationConfiguration} (CWBA-120).
 * The nodes, stored ACLs (metadata entry first), users, groups and memberships Jackrabbit 2 had
 * (acl-decision-fixture.txt) are recreated in Oak; then each user logs in and every row of acl-decision-matrix.txt
 * is checked through plain JCR: hasPrivileges for the Pentaho permissions (as JcrRepositoryFileAclDao.hasAccess does),
 * nodeExists for visibility, and getPrivileges for the privileges.
 * <p>
 * Oak names some privileges differently (it splits jcr:read and jcr:modifyProperties into rep:* parts and adds
 * privileges of its own to jcr:all), so privileges are compared in Jackrabbit 2's terms. Oak cannot report the
 * privileges on a node the session cannot see; those rows compare the permissions and visibility only (the
 * evaluator-level test covers their privileges).
 */
@SuppressWarnings( "nls" )
public class PentahoAuthorizationOakTest {

  private static final File RECORDED = new File( "../repository/src/it/resources" );

  private static final String PASSWORD = "password";

  private static final Map<String, String[]> PERMISSIONS = new LinkedHashMap<>();

  static {
    PERMISSIONS.put( "READ", new String[] { "jcr:read", "jcr:readAccessControl" } );
    PERMISSIONS.put( "WRITE", new String[] { "jcr:addChildNodes", "jcr:removeChildNodes", "jcr:versionManagement",
      "jcr:lockManagement", "jcr:modifyProperties", "jcr:nodeTypeManagement", "jcr:modifyAccessControl" } );
    PERMISSIONS.put( "DELETE", new String[] { "jcr:removeNode" } );
    PERMISSIONS.put( "ACL_MANAGEMENT", new String[] { "pho:aclManagement" } );
  }

  @Test
  public void oakReachesTheJackrabbit2Decisions() throws Exception {
    Fixture f = Fixture.read( new File( RECORDED, "acl-decision-fixture.txt" ) );

    PentahoAuthorizationConfiguration authorization = new PentahoAuthorizationConfiguration();
    authorization.setSessionSupport( f.sessionSupport() );
    SecurityProvider security = SecurityProviderBuilder.newBuilder().with(
      new AuthenticationConfigurationImpl(), ConfigurationParameters.EMPTY,
      new PrivilegeConfigurationImpl(), ConfigurationParameters.EMPTY,
      new UserConfigurationImpl(), ConfigurationParameters.EMPTY,
      authorization, ConfigurationParameters.of( ProtectedItemImporter.PARAM_IMPORT_BEHAVIOR,
        ImportBehavior.NAME_BESTEFFORT ),
      new PrincipalConfigurationImpl(), ConfigurationParameters.EMPTY,
      new TokenConfigurationImpl(), ConfigurationParameters.EMPTY ).build();
    Repository repository = new Jcr( new Oak() ).with( security ).createRepository();

    Session admin = org.pentaho.platform.repository2.unified.jcr.backend.oak.OakTestSessions.system( repository );
    try {
      recreate( admin, f );
      List<String> diffs = new ArrayList<>();
      int rows = 0;
      for ( String row : f.expected ) {
        rows++;
        String[] t = row.split( " " );
        String actual = decide( repository, f, t[ 0 ], t[ 1 ], !row.contains( "GET=N" ) );
        String expected = t[ 6 ].equals( "GET=N" ) ? String.join( " ", Arrays.copyOf( t, 8 ) ) : row;
        if ( !actual.equals( expected ) ) {
          diffs.add( "  expected " + expected + "\n  actual   " + actual );
        }
      }
      if ( !diffs.isEmpty() ) {
        fail( diffs.size() + " of " + rows + " decisions differ on Oak:\n" + String.join( "\n", diffs ) );
      }
    } finally {
      admin.logout();
      ( (org.apache.jackrabbit.api.JackrabbitRepository) repository ).shutdown();
    }
  }

  /** One row, decided by logging in as the user. */
  private static String decide( Repository repository, Fixture f, String rel, String user, boolean comparePrivileges )
    throws Exception {
    String principal = f.users.get( user )[ 0 ];
    Session s = repository.login( new SimpleCredentials( principal, PASSWORD.toCharArray() ) );
    try {
      String abs = f.absolute.get( rel );
      AccessControlManager acm = s.getAccessControlManager();
      boolean visible = s.nodeExists( abs );
      StringBuilder row = new StringBuilder( rel + " " + user );
      for ( Map.Entry<String, String[]> p : PERMISSIONS.entrySet() ) {
        boolean has;
        try {
          has = acm.hasPrivileges( abs, privileges( acm, p.getValue() ) );
        } catch ( PathNotFoundException e ) {
          has = false;
        }
        row.append( ' ' ).append( p.getKey() ).append( '=' ).append( visible && has ? 'Y' : 'N' );
      }
      row.append( " GET=" ).append( visible ? 'Y' : 'N' );
      row.append( " OPS=read:" ).append( yn( s.hasPermission( abs, Session.ACTION_READ ) ) )
        .append( ",set_property:" ).append( yn( s.hasPermission( abs + "/opsProbe", Session.ACTION_SET_PROPERTY ) ) )
        .append( ",add_node:" ).append( yn( s.hasPermission( abs + "/opsProbe", Session.ACTION_ADD_NODE ) ) )
        .append( ",remove:" ).append( yn( s.hasPermission( abs, Session.ACTION_REMOVE ) ) );
      if ( comparePrivileges && visible ) {
        row.append( " PRIVS=" ).append( inJackrabbit2Terms( acm.getPrivileges( abs ) ) );
      }
      return row.toString();
    } finally {
      s.logout();
    }
  }

  private static char yn( boolean b ) {
    return b ? 'Y' : 'N';
  }

  private static Privilege[] privileges( AccessControlManager acm, String... names ) throws Exception {
    Privilege[] p = new Privilege[ names.length ];
    for ( int i = 0; i < names.length; i++ ) {
      p[ i ] = acm.privilegeFromName( names[ i ] );
    }
    return p;
  }

  /** Oak's leaf privileges, renamed and trimmed to Jackrabbit 2's vocabulary. */
  private static String inJackrabbit2Terms( Privilege[] held ) {
    Set<String> leaves = new HashSet<>();
    for ( Privilege p : held ) {
      addLeaves( p, leaves );
    }
    Set<String> jr2 = new TreeSet<>();
    if ( leaves.contains( "rep:readNodes" ) && leaves.contains( "rep:readProperties" ) ) {
      jr2.add( "jcr:read" );
    }
    if ( leaves.containsAll( Arrays.asList( "rep:addProperties", "rep:alterProperties", "rep:removeProperties" ) ) ) {
      jr2.add( "jcr:modifyProperties" );
    }
    Set<String> jr2Leaves = PentahoAccessEvaluatorMatrixTest.JR2_PRIVILEGES.expand(
      new HashSet<>( Arrays.asList( "jcr:all" ) ) );
    for ( String l : leaves ) {
      if ( jr2Leaves.contains( l ) ) {
        jr2.add( l );
      }
    }
    return jr2.isEmpty() ? "none" : String.join( ",", jr2 );
  }

  private static void addLeaves( Privilege p, Set<String> leaves ) {
    if ( p.isAggregate() ) {
      for ( Privilege c : p.getDeclaredAggregatePrivileges() ) {
        addLeaves( c, leaves );
      }
    } else {
      leaves.add( p.getName() );
    }
  }

  /** Users, groups, owners, nodes and ACLs as Jackrabbit 2 had them. */
  private static void recreate( Session admin, Fixture f ) throws Exception {
    admin.getWorkspace().getNamespaceRegistry().registerNamespace( "pho", "http://www.pentaho.org/jcr/2.0" );
    ( (JackrabbitWorkspace) admin.getWorkspace() ).getPrivilegeManager().registerPrivilege( "pho:aclManagement",
      false, new String[ 0 ] );

    UserManager um = ( (JackrabbitSession) admin ).getUserManager();
    Set<String> users = new LinkedHashSet<>();
    for ( String[] u : f.users.values() ) {
      users.add( u[ 0 ] );
    }
    users.addAll( f.existingOwners );
    for ( String u : users ) {
      if ( um.getAuthorizable( u ) == null ) {
        um.createUser( u, PASSWORD );
      }
    }
    for ( String[] u : f.users.values() ) {
      User user = (User) um.getAuthorizable( u[ 0 ] );
      for ( String g : u[ 1 ].split( "," ) ) {
        if ( "everyone".equals( g ) || g.isEmpty() ) {
          continue;
        }
        Group group = um.getAuthorizable( g ) == null ? um.createGroup( g ) : (Group) um.getAuthorizable( g );
        group.addMember( user );
      }
    }
    admin.save();

    Set<String> paths = new TreeSet<>( f.acls.keySet() );
    paths.addAll( f.absolute.values() );
    for ( String p : paths ) {
      Node n = admin.getRootNode();
      for ( String name : p.substring( 1 ).split( "/" ) ) {
        if ( name.isEmpty() ) {
          continue;
        }
        n = n.hasNode( name ) ? n.getNode( name ) : n.addNode( name, "nt:unstructured" );
      }
    }
    admin.save();

    AccessControlManager acm = admin.getAccessControlManager();
    for ( Map.Entry<String, List<PentahoAce>> acl : f.acls.entrySet() ) {
      JackrabbitAccessControlList list = AccessControlUtils.getAccessControlList( acm, acl.getKey() );
      for ( javax.jcr.security.AccessControlEntry e : list.getAccessControlEntries() ) {
        list.removeAccessControlEntry( e );
      }
      for ( PentahoAce ace : acl.getValue() ) {
        Principal principal = new PrincipalImpl( ace.getPrincipal() );
        list.addEntry( principal, privileges( acm, ace.getPrivileges().toArray( new String[ 0 ] ) ), ace.isAllow() );
      }
      acm.setPolicy( acl.getKey(), list );
    }
    admin.save();
  }

  /** acl-decision-fixture.txt and acl-decision-matrix.txt, parsed. */
  static final class Fixture {
    final Map<String, String> absolute = new HashMap<>();
    final Map<String, List<PentahoAce>> acls = new LinkedHashMap<>();
    final Map<String, String[]> users = new LinkedHashMap<>();
    final Set<String> existingOwners = new LinkedHashSet<>();
    final Map<String, Set<String>> logicalRoles = new HashMap<>();
    final List<String> expected = new ArrayList<>();
    String tenantRoot;

    static Fixture read( File fixture ) throws Exception {
      Fixture f = new Fixture();
      String current = null;
      for ( String line : Files.readAllLines( fixture.toPath(), StandardCharsets.UTF_8 ) ) {
        String[] t = line.split( " " );
        switch ( t[ 0 ] ) {
          case "USER":
            f.users.put( t[ 1 ], new String[] { t[ 2 ], t.length > 3 ? t[ 3 ] : "" } );
            break;
          case "LOGICAL":
            f.logicalRoles.put( t[ 1 ], new HashSet<>( Arrays.asList( t.length > 2 ? t[ 2 ].split( "," )
              : new String[ 0 ] ) ) );
            break;
          case "TENANT":
            f.tenantRoot = t[ 1 ];
            break;
          case "MAP":
            f.absolute.put( t[ 1 ], t[ 2 ] );
            break;
          case "ACL":
            current = t[ 1 ];
            f.acls.put( current, new ArrayList<>() );
            break;
          case "ACE":
            f.acls.get( current ).add( new PentahoAce( t[ 2 ], "allow".equals( t[ 1 ] ),
              new LinkedHashSet<>( Arrays.asList( t[ 3 ].split( "," ) ) ) ) );
            break;
          case "OWNER":
            if ( Boolean.parseBoolean( t[ 2 ] ) ) {
              f.existingOwners.add( t[ 1 ] );
            }
            break;
          default:
        }
      }
      for ( String line : Files.readAllLines( new File( fixture.getParentFile(), "acl-decision-matrix.txt" ).toPath(),
        StandardCharsets.UTF_8 ) ) {
        if ( !line.startsWith( "#" ) && !line.trim().isEmpty() ) {
          f.expected.add( line.replaceAll( " +", " " ) );
        }
      }
      return f;
    }

    /** Magic ACEs and owner names per user, from the recorded logical roles and tenant. */
    PentahoSessionSupport sessionSupport() throws Exception {
      List<PentahoMagicAces.Rule> rules = PentahoMagicAces.loadRules();
      Map<String, String> userByPrincipal = new HashMap<>();
      users.forEach( ( user, p ) -> userByPrincipal.put( p[ 0 ], user ) );
      return new PentahoSessionSupport() {
        @Override
        public PentahoAccessEvaluator.MagicAceSource magicAces( String userPrincipal, Set<String> groups ) {
          String user = userByPrincipal.get( userPrincipal );
          return user == null ? PentahoAccessEvaluator.MagicAceSource.NONE
            : new PentahoMagicAces( rules, tenantRoot, userPrincipal, logicalRoles.get( user ) );
        }

        @Override
        public String ownerPrincipal( String owner, String userPrincipal ) {
          return owner.contains( "-/" ) ? owner : owner + userPrincipal.substring( userPrincipal.indexOf( '-' ) );
        }
      };
    }
  }
}
