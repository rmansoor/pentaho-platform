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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.migration;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.Property;
import javax.jcr.PropertyIterator;
import javax.jcr.PropertyType;
import javax.jcr.Session;
import javax.jcr.Value;
import javax.jcr.version.VersionIterator;

import org.pentaho.platform.repository2.unified.jcr.backend.oak.migration.MigrationReport.Level;

/**
 * Compares the copy with its source: every node (content, access control lists, stored users and groups) with its
 * properties, and the number of versions of each versioned node. Left out: /jcr:system (compared through the
 * versions), Oak's /oak:index, and the properties the repair adds (jcr:versionHistory, jcr:baseVersion,
 * jcr:predecessors). Binaries are compared by length.
 */
public class Verifier {

  static final String STEP = "verify";

  /** Users and groups are compared by principal ({@link #authorizables}): Oak keeps both workspaces' in one tree. */
  private static final Set<String> SKIPPED_PATHS = new HashSet<>( Arrays.asList( "/jcr:system", "/oak:index",
    "/rep:security" ) );

  /** Oak's own users: its admin loses its password on Oak (OakRepositoryBackend), anonymous is Oak's. */
  private static final Set<String> OAK_USERS = new HashSet<>( Arrays.asList( "admin", "anonymous" ) );

  private static final Set<String> SKIPPED_PROPERTIES = new HashSet<>( Arrays.asList( "jcr:versionHistory",
    "jcr:baseVersion", "jcr:predecessors" ) );

  private final MigrationReport report;

  public Verifier( MigrationReport report ) {
    this.report = report;
  }

  /**
   * @param source         the default workspace of the source
   * @param sourceSecurity Jackrabbit's security workspace of the source, or null
   * @param target         the copy
   */
  public void run( Session source, Session sourceSecurity, Session target ) throws Exception {
    // the default workspace's: oak-upgrade does not copy the security workspace (Preflight reports what is there)
    Map<String, String> sourceUsers = new HashMap<>();
    authorizables( source, sourceUsers );
    Map<String, String> targetUsers = new HashMap<>();
    authorizables( target, targetUsers );
    report.count( "users and groups compared", sourceUsers.size() );
    for ( Map.Entry<String, String> e : new java.util.TreeMap<>( sourceUsers ).entrySet() ) {
      if ( OAK_USERS.contains( e.getKey() ) ) {
        continue;
      }
      String copied = targetUsers.get( e.getKey() );
      if ( copied == null ) {
        report.add( Level.ERROR, STEP, "users and groups missing in Oak", e.getKey() );
      } else if ( !copied.equals( e.getValue() ) ) {
        report.add( Level.ERROR, STEP, "users and groups whose password or state differs", e.getKey() );
      }
    }
    Map<String, String> sourceNodes = new HashMap<>();
    Map<String, Integer> sourceVersions = new HashMap<>();
    walk( source.getRootNode(), sourceNodes, sourceVersions );
    Map<String, String> targetNodes = new HashMap<>();
    Map<String, Integer> targetVersions = new HashMap<>();
    walk( target.getRootNode(), targetNodes, targetVersions );
    report.count( "nodes compared", sourceNodes.size() );
    for ( Map.Entry<String, String> e : new java.util.TreeMap<>( sourceNodes ).entrySet() ) {
      String copied = targetNodes.get( e.getKey() );
      if ( copied == null ) {
        report.add( Level.ERROR, STEP, "nodes missing in Oak", e.getKey() );
      } else if ( !copied.equals( e.getValue() ) ) {
        report.add( Level.ERROR, STEP, "nodes whose properties differ", e.getKey() );
      }
    }
    for ( String path : new TreeSet<>( targetNodes.keySet() ) ) {
      if ( !sourceNodes.containsKey( path ) && !isOakOnly( path ) ) {
        report.add( Level.WARNING, STEP, "nodes only in Oak", path );
      }
    }
    report.count( "versioned nodes compared", sourceVersions.size() );
    for ( Map.Entry<String, Integer> e : sourceVersions.entrySet() ) {
      Integer copied = targetVersions.get( e.getKey() );
      if ( !e.getValue().equals( copied ) ) {
        report.add( Level.ERROR, STEP, "versioned nodes whose version count differs", e.getKey() + ": "
          + e.getValue() + " -> " + copied );
      }
    }
  }

  private static boolean isOakOnly( String path ) {
    return false;
  }

  /** Users and groups under /rep:security by principal name: type, password hash, disabled. */
  private static void authorizables( Session session, Map<String, String> found ) throws Exception {
    if ( session.nodeExists( "/rep:security" ) ) {
      authorizables( session.getNode( "/rep:security" ), found );
    }
  }

  private static void authorizables( Node node, Map<String, String> found ) throws Exception {
    String type = node.getPrimaryNodeType().getName();
    if ( ( "rep:User".equals( type ) || "rep:Group".equals( type ) || "rep:SystemUser".equals( type ) )
      && node.hasProperty( "rep:principalName" ) ) {
      found.put( node.getProperty( "rep:principalName" ).getString(), type + "|" + string( node, "rep:password" )
        + "|" + string( node, "rep:disabled" ) );
      return;
    }
    NodeIterator children = node.getNodes();
    while ( children.hasNext() ) {
      authorizables( children.nextNode(), found );
    }
  }

  private static String string( Node node, String property ) throws Exception {
    return node.hasProperty( property ) ? node.getProperty( property ).getString() : "";
  }

  private void walk( Node node, Map<String, String> nodes, Map<String, Integer> versions ) throws Exception {
    String path = node.getPath();
    if ( SKIPPED_PATHS.contains( path ) ) {
      return;
    }
    nodes.put( path, fingerprint( node ) );
    if ( node.hasProperty( "jcr:isCheckedOut" ) ) {
      try {
        VersionIterator all = node.getSession().getWorkspace().getVersionManager().getVersionHistory( path )
          .getAllVersions();
        int count = 0;
        while ( all.hasNext() ) {
          all.nextVersion();
          count++;
        }
        versions.put( path, count );
      } catch ( javax.jcr.UnsupportedRepositoryOperationException e ) {
        versions.put( path, -1 );
      }
    }
    NodeIterator children = node.getNodes();
    while ( children.hasNext() ) {
      walk( children.nextNode(), nodes, versions );
    }
  }

  /** The node's type and properties, in a form both repositories give alike. */
  static String fingerprint( Node node ) throws Exception {
    List<String> props = new ArrayList<>();
    props.add( "type=" + node.getPrimaryNodeType().getName() );
    PropertyIterator it = node.getProperties();
    while ( it.hasNext() ) {
      Property p = it.nextProperty();
      String name = p.getName();
      if ( SKIPPED_PROPERTIES.contains( name ) || "jcr:primaryType".equals( name ) ) {
        continue;
      }
      List<String> values = new ArrayList<>();
      for ( Value v : p.isMultiple() ? p.getValues() : new Value[] { p.getValue() } ) {
        values.add( text( v ) );
      }
      if ( "jcr:mixinTypes".equals( name ) ) {
        Collections.sort( values );
      }
      props.add( name + "=" + values );
    }
    Collections.sort( props );
    MessageDigest sha = MessageDigest.getInstance( "SHA-256" );
    return Base64.getEncoder().encodeToString( sha.digest( String.join( "\n", props ).getBytes(
      java.nio.charset.StandardCharsets.UTF_8 ) ) );
  }

  private static String text( Value v ) throws Exception {
    switch ( v.getType() ) {
      case PropertyType.BINARY:
        return "binary:" + v.getBinary().getSize();
      case PropertyType.DATE:
        return "date:" + v.getDate().getTimeInMillis();
      case PropertyType.DOUBLE:
        return "double:" + v.getDouble();
      case PropertyType.DECIMAL:
        return "decimal:" + v.getDecimal().stripTrailingZeros().toPlainString();
      default:
        return PropertyType.nameFromValue( v.getType() ) + ":" + v.getString();
    }
  }
}
