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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.jcr.Session;
import javax.jcr.nodetype.NodeType;
import javax.jcr.nodetype.NodeTypeIterator;
import javax.jcr.nodetype.NodeTypeManager;
import javax.jcr.nodetype.NodeTypeTemplate;

import org.apache.jackrabbit.oak.api.PropertyState;
import org.apache.jackrabbit.oak.api.Type;
import org.apache.jackrabbit.oak.spi.commit.CommitInfo;
import org.apache.jackrabbit.oak.spi.commit.EmptyHook;
import org.apache.jackrabbit.oak.spi.state.NodeBuilder;
import org.apache.jackrabbit.oak.spi.state.NodeState;
import org.apache.jackrabbit.oak.spi.state.NodeStore;
import org.apache.jackrabbit.util.ISO8601;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.migration.MigrationReport.Level;

/**
 * What oak-upgrade leaves for Pentaho to fix:
 * <ul>
 * <li>folders under /rep:security it copies without a primary type (Oak then cannot add users there);</li>
 * <li>simple versioning: Jackrabbit 2 versions Pentaho files through a mixin extending mix:simpleVersionable
 * (pho_mix:pentahoVersionable), Oak only versions mix:versionable. The copied files keep their history but have no
 * jcr:versionHistory, jcr:baseVersion or jcr:predecessors, so Oak refuses both the mixin as Pentaho registers it on
 * Oak (extending mix:versionable) and any checkin. {@link #linkVersionHistories} links each file to its copied
 * history, then {@link #upgradeSimpleVersioningTypes} re-registers the mixins.</li>
 * </ul>
 */
public class Repairs {

  static final String STEP = "repair";

  private static final String SIMPLE_VERSIONABLE = "mix:simpleVersionable";

  private final MigrationReport report;

  public Repairs( MigrationReport report ) {
    this.report = report;
  }

  /** Node store level, before the repository is opened on Oak. */
  public void run( NodeStore store ) throws Exception {
    NodeBuilder root = store.getRoot().builder();
    typeFolders( root.getChildNode( "rep:security" ) );
    linkVersionHistories( store.getRoot(), root );
    store.merge( root, EmptyHook.INSTANCE, CommitInfo.EMPTY );
  }

  private void typeFolders( NodeBuilder folder ) {
    if ( !folder.exists() ) {
      return;
    }
    if ( !folder.hasProperty( "jcr:primaryType" ) ) {
      folder.setProperty( "jcr:primaryType", "rep:AuthorizableFolder", Type.NAME );
      report.count( "untyped folders under /rep:security typed", 1 );
    }
    for ( String name : folder.getChildNodeNames() ) {
      NodeBuilder child = folder.getChildNode( name );
      PropertyState type = child.getProperty( "jcr:primaryType" );
      if ( type == null || "rep:AuthorizableFolder".equals( type.getValue( Type.NAME ) ) ) {
        typeFolders( child );
      }
    }
  }

  /** Types whose supertypes, as Oak recorded them from the copy, include mix:simpleVersionable. */
  static Set<String> simpleVersionableTypes( NodeState root ) {
    Set<String> types = new HashSet<>();
    NodeState registry = root.getChildNode( "jcr:system" ).getChildNode( "jcr:nodeTypes" );
    for ( String name : registry.getChildNodeNames() ) {
      PropertyState supertypes = registry.getChildNode( name ).getProperty( "rep:supertypes" );
      if ( supertypes != null ) {
        for ( String s : supertypes.getValue( Type.NAMES ) ) {
          if ( SIMPLE_VERSIONABLE.equals( s ) ) {
            types.add( name );
          }
        }
      }
    }
    types.add( SIMPLE_VERSIONABLE );
    return types;
  }

  private void linkVersionHistories( NodeState before, NodeBuilder root ) {
    Set<String> types = simpleVersionableTypes( before );
    Map<String, NodeState> histories = new HashMap<>();
    collectHistories( before.getChildNode( "jcr:system" ).getChildNode( "jcr:versionStorage" ), histories );
    report.count( "version histories found", histories.size() );
    walk( before, root, "", types, histories );
  }

  private static void collectHistories( NodeState folder, Map<String, NodeState> histories ) {
    for ( String name : folder.getChildNodeNames() ) {
      NodeState child = folder.getChildNode( name );
      if ( "nt:versionHistory".equals( child.getName( "jcr:primaryType" ) ) ) {
        String uuid = child.getString( "jcr:versionableUuid" );
        if ( uuid != null ) {
          histories.put( uuid, child );
        }
      } else {
        collectHistories( child, histories );
      }
    }
  }

  private void walk( NodeState node, NodeBuilder builder, String path, Set<String> types,
                     Map<String, NodeState> histories ) {
    if ( "/jcr:system".equals( path ) || "/oak:index".equals( path ) ) {
      return;
    }
    if ( isOfType( node, types ) && !node.hasProperty( "jcr:versionHistory" ) ) {
      link( node, builder, path.isEmpty() ? "/" : path, histories );
    }
    for ( String name : node.getChildNodeNames() ) {
      walk( node.getChildNode( name ), builder.getChildNode( name ), path + "/" + name, types, histories );
    }
  }

  private static boolean isOfType( NodeState node, Set<String> types ) {
    if ( types.contains( node.getName( "jcr:primaryType" ) ) ) {
      return true;
    }
    for ( String mixin : node.getNames( "jcr:mixinTypes" ) ) {
      if ( types.contains( mixin ) ) {
        return true;
      }
    }
    return false;
  }

  private void link( NodeState node, NodeBuilder builder, String path, Map<String, NodeState> histories ) {
    String uuid = node.getString( "jcr:uuid" );
    NodeState history = uuid == null ? null : histories.get( uuid );
    if ( history == null ) {
      report.add( Level.ERROR, STEP, "versioned nodes without a version history (Oak cannot version them)", path );
      return;
    }
    String base = latestVersion( history );
    if ( base == null ) {
      report.add( Level.ERROR, STEP, "version histories without versions", path );
      return;
    }
    builder.setProperty( "jcr:versionHistory", history.getString( "jcr:uuid" ), Type.REFERENCE );
    builder.setProperty( "jcr:baseVersion", base, Type.REFERENCE );
    boolean checkedOut = node.getBoolean( "jcr:isCheckedOut" );
    builder.setProperty( "jcr:predecessors", checkedOut ? Collections.singletonList( base )
      : Collections.<String>emptyList(), Type.REFERENCES );
    report.count( "versioned nodes linked to their history", 1 );
  }

  /** The version with no successors (the history is linear); the latest one if there are several. */
  static String latestVersion( NodeState history ) {
    String latest = null;
    long latestCreated = Long.MIN_VALUE;
    for ( String name : history.getChildNodeNames() ) {
      NodeState v = history.getChildNode( name );
      if ( !"nt:version".equals( v.getName( "jcr:primaryType" ) ) ) {
        continue;
      }
      PropertyState successors = v.getProperty( "jcr:successors" );
      boolean leaf = successors == null || successors.count() == 0;
      PropertyState createdProperty = v.getProperty( "jcr:created" );
      long created = createdProperty == null ? 0
        : ISO8601.parse( createdProperty.getValue( Type.DATE ) ).getTimeInMillis();
      if ( leaf && ( latest == null || created >= latestCreated ) ) {
        latest = v.getString( "jcr:uuid" );
        latestCreated = created;
      }
    }
    return latest;
  }

  /**
   * Re-registers each type declaring mix:simpleVersionable as a supertype with mix:versionable instead, as the Oak
   * backend registers Pentaho's (VersionableNtdProvider); needs the histories linked first.
   */
  public void upgradeSimpleVersioningTypes( Session session ) throws Exception {
    NodeTypeManager ntm = session.getWorkspace().getNodeTypeManager();
    List<NodeTypeTemplate> changed = new ArrayList<>();
    NodeTypeIterator all = ntm.getAllNodeTypes();
    while ( all.hasNext() ) {
      NodeType type = all.nextNodeType();
      String[] supertypes = type.getDeclaredSupertypeNames();
      boolean simple = false;
      for ( int i = 0; i < supertypes.length; i++ ) {
        if ( SIMPLE_VERSIONABLE.equals( supertypes[ i ] ) ) {
          supertypes[ i ] = "mix:versionable";
          simple = true;
        }
      }
      if ( simple && !type.getName().startsWith( "mix:" ) && !type.getName().startsWith( "nt:" ) ) {
        @SuppressWarnings( "unchecked" )
        NodeTypeTemplate template = ntm.createNodeTypeTemplate( type );
        template.setDeclaredSuperTypeNames( supertypes );
        changed.add( template );
      }
    }
    for ( NodeTypeTemplate t : changed ) {
      try {
        ntm.registerNodeType( t, true );
        report.count( "types moved from mix:simpleVersionable to mix:versionable", 1 );
      } catch ( Exception e ) {
        report.add( Level.ERROR, STEP, "types that could not be moved to mix:versionable", t.getName() + ": " + e );
      }
    }
  }
}
