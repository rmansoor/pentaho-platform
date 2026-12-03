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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

/**
 * Replays what Jackrabbit 2 stored (acl-decision-fixture.txt: ACLs, session principals, owners) through
 * {@link PentahoAccessEvaluator} and checks that it reaches the decisions Jackrabbit 2 reached
 * (acl-decision-matrix.txt). Both files are recorded by AclDecisionMatrixIT in the repository module.
 * <p>
 * hasAccess is decided as JcrRepositoryFileAclDao does: the Pentaho permission's privileges (as mapped by
 * DefaultPermissionConversionHelper) must all be held, and a node the session cannot read gives no access at all.
 */
@SuppressWarnings( "nls" )
public class PentahoAccessEvaluatorMatrixTest {

  private static final File RECORDED = new File( "../repository/src/it/resources" );

  /** DefaultPermissionConversionHelper's mapping, as used by hasAccess. */
  private static final Map<String, Set<String>> PERMISSIONS = new LinkedHashMap<>();

  static {
    PERMISSIONS.put( "READ", set( "jcr:read", "jcr:readAccessControl" ) );
    PERMISSIONS.put( "WRITE", set( "jcr:addChildNodes", "jcr:removeChildNodes", "jcr:versionManagement",
      "jcr:lockManagement", "jcr:modifyProperties", "jcr:nodeTypeManagement", "jcr:modifyAccessControl" ) );
    PERMISSIONS.put( "DELETE", set( "jcr:removeNode" ) );
    PERMISSIONS.put( "ACL_MANAGEMENT", set( "pho:aclManagement" ) );
  }

  /** Jackrabbit 2's aggregate privileges (pho:aclManagement is registered as part of jcr:all). */
  static final PentahoAccessEvaluator.PrivilegeExpander JR2_PRIVILEGES = names -> {
    Set<String> leaves = new LinkedHashSet<>();
    for ( String n : names ) {
      switch ( n ) {
        case "jcr:all":
          leaves.addAll( set( "jcr:read", "jcr:modifyProperties", "jcr:addChildNodes", "jcr:removeNode",
            "jcr:removeChildNodes", "jcr:readAccessControl", "jcr:modifyAccessControl", "jcr:lockManagement",
            "jcr:versionManagement", "jcr:nodeTypeManagement", "jcr:retentionManagement",
            "jcr:lifecycleManagement", "jcr:workspaceManagement", "jcr:nodeTypeDefinitionManagement",
            "jcr:namespaceManagement", "rep:privilegeManagement", "pho:aclManagement" ) );
          break;
        case "rep:write":
          leaves.addAll( set( "jcr:modifyProperties", "jcr:addChildNodes", "jcr:removeNode", "jcr:removeChildNodes",
            "jcr:nodeTypeManagement" ) );
          break;
        case "jcr:write":
          leaves.addAll( set( "jcr:modifyProperties", "jcr:addChildNodes", "jcr:removeNode",
            "jcr:removeChildNodes" ) );
          break;
        default:
          leaves.add( n );
      }
    }
    return leaves;
  };

  @Test
  public void reproducesTheRecordedDecisions() throws Exception {
    Map<String, String> absolute = new HashMap<>();
    Map<String, List<PentahoAce>> stored = new HashMap<>();
    Map<String, String[]> users = new LinkedHashMap<>();
    Set<String> existingOwners = new HashSet<>();
    Map<String, Set<String>> logicalRoles = new HashMap<>();
    String tenantRoot = null;
    String current = null;
    for ( String line : Files.readAllLines( new File( RECORDED, "acl-decision-fixture.txt" ).toPath(),
      StandardCharsets.UTF_8 ) ) {
      String[] t = line.split( " " );
      switch ( t[ 0 ] ) {
        case "USER":
          users.put( t[ 1 ], new String[] { t[ 2 ], t.length > 3 ? t[ 3 ] : "" } );
          break;
        case "MAP":
          absolute.put( t[ 1 ], t[ 2 ] );
          break;
        case "ACL":
          current = t[ 1 ];
          stored.put( current, new ArrayList<>() );
          break;
        case "ACE":
          stored.get( current ).add( new PentahoAce( t[ 2 ], "allow".equals( t[ 1 ] ),
            new LinkedHashSet<>( Arrays.asList( t[ 3 ].split( "," ) ) ) ) );
          break;
        case "LOGICAL":
          logicalRoles.put( t[ 1 ], new HashSet<>( Arrays.asList( t.length > 2 ? t[ 2 ].split( "," ) : new String[ 0 ] ) ) );
          break;
        case "TENANT":
          tenantRoot = t[ 1 ];
          break;
        case "OWNER":
          if ( Boolean.parseBoolean( t[ 2 ] ) ) {
            existingOwners.add( t[ 1 ] );
          }
          break;
        default:
          // comments
      }
    }

    List<String> expected = new ArrayList<>();
    for ( String line : Files.readAllLines( new File( RECORDED, "acl-decision-matrix.txt" ).toPath(),
      StandardCharsets.UTF_8 ) ) {
      if ( !line.startsWith( "#" ) && !line.trim().isEmpty() ) {
        // operations (OPS=) need the engine's permission rules: PentahoAuthorizationOakTest checks them on Oak
        expected.add( line.replaceAll( " +", " " ).replaceAll( " OPS=[^ ]*", "" ) );
      }
    }

    List<PentahoMagicAces.Rule> rules = PentahoMagicAces.loadRules();
    List<String> diffs = new ArrayList<>();
    for ( String row : expected ) {
      String[] t = row.split( " " );
      String rel = t[ 0 ];
      String[] principals = users.get( t[ 1 ] );
      Set<String> groups = new HashSet<>( Arrays.asList( principals[ 1 ].split( "," ) ) );
      // the tenant the user belongs to qualifies owner names, as JcrTenantUtils.getTenantedUser does
      String tenant = principals[ 0 ].substring( principals[ 0 ].indexOf( '-' ) );
      PentahoAccessEvaluator evaluator = new PentahoAccessEvaluator( path -> {
        List<PentahoAce> aces = stored.get( path );
        return aces == null ? null : PentahoAcl.fromStoredEntries( aces );
      }, JR2_PRIVILEGES, existingOwners::contains, owner -> owner.contains( "-/" ) ? owner : owner + tenant,
        new PentahoMagicAces( rules, tenantRoot, principals[ 0 ], logicalRoles.get( t[ 1 ] ) ) );

      Set<String> held = evaluator.privileges( absolute.get( rel ), principals[ 0 ], groups );
      boolean readable = held.contains( "jcr:read" );
      StringBuilder actual = new StringBuilder( rel + " " + t[ 1 ] );
      for ( Map.Entry<String, Set<String>> p : PERMISSIONS.entrySet() ) {
        actual.append( ' ' ).append( p.getKey() ).append( '=' )
          .append( readable && held.containsAll( p.getValue() ) ? 'Y' : 'N' );
      }
      actual.append( " GET=" ).append( readable ? 'Y' : 'N' );
      java.util.TreeSet<String> sorted = new java.util.TreeSet<>( held );
      // not visible: "-", as the IT records it on every engine
      actual.append( " PRIVS=" ).append( !readable ? "-" : sorted.isEmpty() ? "none" : String.join( ",", sorted ) );
      if ( !actual.toString().equals( row ) ) {
        diffs.add( "  expected " + row + "\n  actual   " + actual + "\n  entries  "
          + evaluator.entries( absolute.get( rel ) ) );
      }
    }
    if ( !diffs.isEmpty() ) {
      fail( diffs.size() + " of " + expected.size() + " decisions differ from Jackrabbit 2:\n"
        + String.join( "\n", diffs ) );
    }
  }

  private static Set<String> set( String... names ) {
    return new LinkedHashSet<>( Arrays.asList( names ) );
  }
}
