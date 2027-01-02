/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.repository.oak.platform;

import org.pentaho.platform.api.engine.security.userroledao.UserCaches;
import org.apache.jackrabbit.oak.api.PropertyState;
import org.apache.jackrabbit.oak.api.Type;
import org.apache.jackrabbit.oak.spi.commit.CommitInfo;
import org.apache.jackrabbit.oak.spi.commit.Observer;
import org.apache.jackrabbit.oak.spi.state.DefaultNodeStateDiff;
import org.apache.jackrabbit.oak.spi.state.NodeState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Tells the server's user caches ({@link UserCaches}) of changes to users and groups in the repository: this server's
 * own, and, on a cluster, the other nodes' as the document store brings them in (its background read, about once a
 * second). A user added, removed or changed (password, disabled, properties) is forgotten by name; a group changed
 * (members) makes the caches forget everyone, since its old and new members are not known by name here.
 * <p>
 * Meant to run behind a {@code BackgroundObserver}: it diffs the users' and groups' folders of consecutive root
 * states, which is quick when they did not change. Anything it cannot work out makes the caches forget everyone.
 */
public class AuthorizableChangeObserver implements Observer {

  private static final Logger LOG = LoggerFactory.getLogger( AuthorizableChangeObserver.class );

  /** Where a change goes: {@link UserCaches} on a server. */
  public interface Sink {
    void forget( String user );

    void forgetAll();
  }

  /** The server's user caches. */
  public static final Sink USER_CACHES = new Sink() {
    @Override
    public void forget( String user ) {
      UserCaches.forget( user );
    }

    @Override
    public void forgetAll() {
      UserCaches.forgetAll();
    }
  };

  private static final String AUTHORIZABLE_ID = "rep:authorizableId";

  private static final String PRIMARY_TYPE = "jcr:primaryType";

  private final String[] usersPath;

  private final String[] groupsPath;

  private final Sink sink;

  private NodeState previous;

  public AuthorizableChangeObserver( String usersPath, String groupsPath, Sink sink ) {
    this.usersPath = elements( usersPath );
    this.groupsPath = elements( groupsPath );
    this.sink = sink;
  }

  private static String[] elements( String path ) {
    String p = path.startsWith( "/" ) ? path.substring( 1 ) : path;
    return p.isEmpty() ? new String[ 0 ] : p.split( "/" );
  }

  @Override
  public synchronized void contentChanged( NodeState root, CommitInfo info ) {
    NodeState before = previous;
    previous = root;
    if ( before == null ) {
      return; // the state the observer starts from: nothing to compare with
    }
    try {
      Changes changes = new Changes();
      compare( at( before, usersPath ), at( root, usersPath ), changes );
      if ( !changes.everyone ) {
        compare( at( before, groupsPath ), at( root, groupsPath ), changes );
      }
      if ( changes.everyone ) {
        LOG.debug( "Groups changed{}: the user caches forget everyone", info.isExternal() ? " on another node" : "" );
        sink.forgetAll();
      } else {
        for ( String user : changes.users ) {
          LOG.debug( "User {} changed{}", user, info.isExternal() ? " on another node" : "" );
          sink.forget( user );
        }
      }
    } catch ( RuntimeException e ) {
      LOG.warn( "Couldn't tell which users changed; the user caches forget everyone: " + e );
      sink.forgetAll();
    }
  }

  private static NodeState at( NodeState root, String[] path ) {
    NodeState n = root;
    for ( String name : path ) {
      n = n.getChildNode( name );
    }
    return n;
  }

  /** What changed below a users' or groups' folder. */
  private static final class Changes {
    final Set<String> users = new LinkedHashSet<>();
    boolean everyone;
  }

  private static void compare( NodeState before, NodeState after, Changes changes ) {
    if ( changes.everyone || before == after ) {
      return;
    }
    after.compareAgainstBaseState( before, new DefaultNodeStateDiff() {
      @Override
      public boolean childNodeAdded( String name, NodeState added ) {
        collectAll( added, changes );
        return !changes.everyone;
      }

      @Override
      public boolean childNodeDeleted( String name, NodeState deleted ) {
        collectAll( deleted, changes );
        return !changes.everyone;
      }

      @Override
      public boolean childNodeChanged( String name, NodeState b, NodeState a ) {
        if ( isGroup( b ) || isGroup( a ) ) {
          changes.everyone = true;
        } else if ( isUser( b ) || isUser( a ) ) {
          // anything in or below a user's node: password, disabled, properties
          String id = id( a ) != null ? id( a ) : id( b );
          if ( id == null ) {
            changes.everyone = true;
          } else {
            changes.users.add( id );
          }
        } else {
          compare( b, a, changes ); // a folder of users or groups
        }
        return !changes.everyone;
      }
    } );
  }

  /** The users (and groups) in a subtree that was added or removed as a whole. */
  private static void collectAll( NodeState node, Changes changes ) {
    if ( changes.everyone ) {
      return;
    }
    if ( isGroup( node ) ) {
      changes.everyone = true;
      return;
    }
    if ( isUser( node ) ) {
      String id = id( node );
      if ( id == null ) {
        changes.everyone = true;
      } else {
        changes.users.add( id );
      }
      return;
    }
    for ( org.apache.jackrabbit.oak.spi.state.ChildNodeEntry child : node.getChildNodeEntries() ) {
      collectAll( child.getNodeState(), changes );
      if ( changes.everyone ) {
        return;
      }
    }
  }

  private static String type( NodeState node ) {
    PropertyState p = node.getProperty( PRIMARY_TYPE );
    return p == null ? null : p.getValue( Type.NAME );
  }

  private static boolean isUser( NodeState node ) {
    String type = type( node );
    return "rep:User".equals( type ) || "rep:SystemUser".equals( type );
  }

  private static boolean isGroup( NodeState node ) {
    return "rep:Group".equals( type( node ) );
  }

  /** The user's id; a user from an old repository may only have its principal name, which Pentaho makes the same. */
  private static String id( NodeState node ) {
    PropertyState p = node.getProperty( AUTHORIZABLE_ID );
    if ( p == null ) {
      p = node.getProperty( "rep:principalName" );
    }
    return p == null ? null : p.getValue( Type.STRING );
  }
}
