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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.jackrabbit.oak.api.PropertyState;
import org.apache.jackrabbit.oak.api.Root;
import org.apache.jackrabbit.oak.api.Tree;
import org.apache.jackrabbit.oak.api.Type;
import org.apache.jackrabbit.oak.commons.PathUtils;
import org.apache.jackrabbit.oak.plugins.tree.RootProvider;
import org.apache.jackrabbit.oak.plugins.tree.TreeLocation;
import org.apache.jackrabbit.oak.spi.security.Context;
import org.apache.jackrabbit.oak.spi.security.authorization.permission.PermissionProvider;
import org.apache.jackrabbit.oak.spi.security.authorization.permission.Permissions;
import org.apache.jackrabbit.oak.spi.security.authorization.permission.RepositoryPermission;
import org.apache.jackrabbit.oak.spi.security.authorization.permission.TreePermission;
import org.apache.jackrabbit.oak.spi.security.principal.PrincipalProvider;
import org.apache.jackrabbit.oak.spi.security.privilege.PrivilegeBits;
import org.apache.jackrabbit.oak.spi.security.privilege.PrivilegeBitsProvider;
import org.apache.jackrabbit.oak.spi.state.NodeState;

/**
 * Oak's permission provider for a Pentaho session (CWBA-120): every decision comes from
 * {@link PentahoAccessEvaluator}, fed with the ACLs Pentaho stores ({@code rep:policy} trees, metadata entry first).
 * Permissions are derived from the privileges as Oak itself derives them
 * ({@link PrivilegeBits#calculatePermissions}), so e.g. removing a node needs {@code jcr:removeNode} on it and
 * {@code jcr:removeChildNodes} on its parent.
 * <p>
 * Access control content (a {@code rep:policy} tree and its entries) is decided by the node the policy is on.
 * Repository-level operations (namespace and node type registration) are not allowed: Pentaho does them with the
 * admin session, which does not get this provider.
 */
public final class PentahoPermissionProvider implements PermissionProvider {

  static final String POLICY = "rep:policy";

  /** Version storage: decided by the versioned node's ACL, as Jackrabbit 2 did (PentahoEntryCollector#getVersionable). */
  static final String VERSION_STORE = "/jcr:system/jcr:versionStorage";

  private String workspaceName = "default";

  /**
   * Readable by every session, as with Oak's default provider (its {@code readPaths}): node types, namespaces and
   * privileges, which JCR clients need to work at all.
   */
  static final List<String> READ_PATHS = Collections.unmodifiableList( new ArrayList<>( java.util.Arrays.asList(
    "/jcr:system/jcr:nodeTypes", "/jcr:system/rep:namespaces", "/jcr:system/rep:privileges" ) ) );

  /**
   * Oak's own content, which Jackrabbit 2 had no counterpart of, is not for Pentaho sessions: the permission store
   * lists every ACL's principals and paths, and the indexes map identifiers and properties to paths. Pentaho's root
   * ACL lets everyone read (as on Jackrabbit 2), which these would otherwise inherit (security review, CWBA-120).
   * Oak's query engine reads indexes without session permissions, so queries still work.
   */
  static final List<String> DENIED_PATHS = Collections.unmodifiableList( new ArrayList<>( java.util.Arrays.asList(
    "/oak:index", "/jcr:system/rep:permissionStore" ) ) );

  /** At or below one of READ_PATHS (plain string checks: Oak hands the provider valid, absolute paths). */
  static boolean isReadPath( String path ) {
    return isAtOrBelow( path, READ_PATHS );
  }

  private static boolean isAtOrBelow( String path, List<String> roots ) {
    for ( String root : roots ) {
      if ( path.startsWith( root ) && ( path.length() == root.length() || path.charAt( root.length() ) == '/' ) ) {
        return true;
      }
    }
    return false;
  }

  static boolean isDenied( String path ) {
    return isAtOrBelow( path, DENIED_PATHS );
  }

  private final Root sessionRoot;

  private final RootProvider rootProvider;

  private final Context acContext;

  private final PrincipalProvider principals;

  private final PentahoSessionSupport support;

  private final String user;

  private final Set<String> groups;

  private Root readOnly;

  private PrivilegeBitsProvider bitsProvider;

  private PentahoAccessEvaluator evaluator;

  /**
   * Most paths any of the per-snapshot caches below keeps; beyond it the least recently used go (review of #20). A
   * request session is refreshed long before this; a long-lived session walking a large repository (an export, the
   * migration's verification) would otherwise keep an entry per node until its next refresh.
   */
  static final int CACHE_LIMIT = 50_000;

  static <K, V> Map<K, V> boundedCache() {
    return boundedCache( CACHE_LIMIT );
  }

  /** A map that keeps at most {@code limit} entries, dropping the least recently used beyond it. */
  static <K, V> Map<K, V> boundedCache( int limit ) {
    return new java.util.LinkedHashMap<K, V>( 1024, 0.75f, true ) {
      @Override
      protected boolean removeEldestEntry( Map.Entry<K, V> eldest ) {
        return size() > limit;
      }
    };
  }

  private final Map<String, PrivilegeBits> bitsCache = boundedCache();

  /**
   * Decisions and stored ACLs per path, for the snapshot (readOnly) they were read from: cleared on refresh, like
   * bitsCache. Without them every read check (each node and each property) re-read the ACLs of the node and its
   * ancestors (CWBA-125).
   */
  private final Map<String, Long> permissionsCache = boundedCache();

  private final Map<String, java.util.Optional<PentahoAcl>> aclCache = boundedCache();

  /**
   * Privilege bits by entry list. The evaluator hands nodes that inherit from the same ACL, with the same owner, one
   * shared list, so a tree walk evaluates it once per folder and owner rather than once per file (CWBA-125). Keyed by
   * identity: comparing the lists would cost about as much as evaluating them.
   */
  private final Map<List<PentahoAce>, PrivilegeBits> bitsByEntries = new java.util.IdentityHashMap<>();

  /** Leaf privileges by privilege names (see #expand). */
  private final Map<Set<String>, Set<String>> expandCache = boundedCache();

  /** The session's tenant root folder, or null (see PentahoSessionSupport#tenantRootFolder). */
  private final String tenantRoot;

  /** The session's magic ACEs. */
  private final PentahoAccessEvaluator.MagicAceSource magicAces;

  /** What the cached decisions were made for (MagicAceSource#version). */
  private Object magicAcesVersion;

  /**
   * @param sessionRoot  the session's root (ACLs are read through a read-only copy that bypasses permissions)
   * @param rootProvider creates that read-only copy
   * @param acContext    recognises access control content
   * @param principals   resolves principal names (is the owner still known?)
   * @param user         the session's user principal name
   * @param groups       the session's group principal names
   */
  public PentahoPermissionProvider( Root sessionRoot, RootProvider rootProvider, Context acContext,
                                    PrincipalProvider principals, PentahoSessionSupport support, String user,
                                    Set<String> groups ) {
    this.sessionRoot = sessionRoot;
    this.rootProvider = rootProvider;
    this.acContext = acContext;
    this.principals = principals;
    this.support = support == null ? PentahoSessionSupport.NONE : support;
    this.user = user;
    this.groups = groups;
    this.tenantRoot = this.support.tenantRootFolder( user );
    // once per session: resolving them may read the role bindings (PlatformSessionSupport)
    this.magicAces = this.support.magicAces( user, groups );
    refresh();
  }

  /** The workspace whose versionable paths Oak records on version histories. */
  void setWorkspaceName( String workspaceName ) {
    if ( workspaceName != null ) {
      this.workspaceName = workspaceName;
    }
  }

  @Override
  public void refresh() {
    readOnly = rootProvider.createReadOnlyRoot( sessionRoot );
    bitsProvider = new PrivilegeBitsProvider( readOnly );
    bitsCache.clear();
    permissionsCache.clear();
    aclCache.clear();
    bitsByEntries.clear();
    expandCache.clear();
    magicAcesVersion = magicAces.version();
    evaluator = new PentahoAccessEvaluator( this::acl, this::expand,
      name -> principals.getPrincipal( name ) != null, owner -> support.ownerPrincipal( owner, user ), magicAces );
  }

  // ---------------------------------------------------------------------------------------------- privileges

  @Override
  public Set<String> getPrivileges( Tree tree ) {
    checkMagicAces();
    if ( tree == null || isDenied( tree.getPath() ) ) {
      return Collections.emptySet();
    }
    return bitsProvider.getPrivilegeNames( bits( decidingPath( tree.getPath() ) ) );
  }

  @Override
  public boolean hasPrivileges( Tree tree, String... privilegeNames ) {
    checkMagicAces();
    if ( tree == null || isDenied( tree.getPath() ) ) {
      return false;
    }
    return bits( decidingPath( tree.getPath() ) ).includes( bitsProvider.getBits( privilegeNames ) );
  }

  @Override
  public RepositoryPermission getRepositoryPermission() {
    return RepositoryPermission.EMPTY;
  }

  // --------------------------------------------------------------------------------------------- permissions

  @Override
  public TreePermission getTreePermission( Tree tree, TreePermission parentPermission ) {
    String path = tree.getPath();
    if ( isInVersionStore( path ) ) {
      return new PathPermission( path, versionableOf( tree ) );
    }
    return new PathPermission( path, null );
  }

  @Override
  public boolean isGranted( Tree tree, PropertyState property, long permissions ) {
    return Permissions.includes( permissions( tree.getPath() ), permissions );
  }

  @Override
  public boolean isGranted( String oakPath, String jcrActions ) {
    TreeLocation location = TreeLocation.create( readOnly, oakPath );
    boolean isAc = acContext.definesLocation( location );
    long required = Permissions.getPermissions( jcrActions, location, isAc );
    // decided at the path itself, existing or not, as Oak's default provider does: for a node to be added there, its
    // parent's privileges are the "parent" in the permission calculation (jcr:addChildNodes)
    return Permissions.includes( permissions( oakPath ), required );
  }

  /** The permissions on a node: from its privileges and its parent's, as Oak computes them. */
  /** Starts over if the magic ACEs now depend on something else (another authentication on this thread). */
  private void checkMagicAces() {
    Object version = magicAces.version();
    if ( version != magicAcesVersion ) {
      refresh();
    }
  }

  long permissions( String path ) {
    checkMagicAces();
    Long cached = permissionsCache.get( path );
    if ( cached == null ) {
      cached = computePermissions( path );
      permissionsCache.put( path, cached );
    }
    return cached;
  }

  private long computePermissions( String path ) {
    if ( isDenied( path ) ) {
      return Permissions.NO_PERMISSION;
    }
    String deciding = decidingPath( path );
    PrivilegeBits parent = PathUtils.denotesRoot( deciding ) ? PrivilegeBits.EMPTY
      : bits( decidingPath( PathUtils.getParentPath( deciding ) ) );
    // Jackrabbit 2: on a Pentaho node that does not inherit, its own entries count as parent rights too
    Set<String> local = isBelowTenantRoot( deciding )
      ? evaluator.localPrivilegesOfNonInheritingNode( deciding, user, groups ) : Collections.<String>emptySet();
    if ( !local.isEmpty() ) {
      parent = PrivilegeBits.getInstance( parent ).add( bitsProvider.getBits( local ) ).unmodifiable();
    }
    return PrivilegeBits.calculatePermissions( bits( deciding ), parent, true );
  }

  /** Jackrabbit 2's isBelowRootFolder: strictly below the session's tenant root folder (no tenant: no limit). */
  private boolean isBelowTenantRoot( String path ) {
    if ( tenantRoot == null ) {
      return true;
    }
    return path.startsWith( tenantRoot + "/" );
  }

  private PrivilegeBits bits( String path ) {
    PrivilegeBits b = bitsCache.get( path );
    if ( b == null ) {
      List<PentahoAce> entries = evaluator.entries( path );
      b = bitsByEntries.get( entries );
      if ( b == null ) {
        b = bitsProvider.getBits( PentahoAccessEvaluator.evaluate( entries, user, groups ) );
        if ( bitsByEntries.size() >= CACHE_LIMIT ) {
          bitsByEntries.clear();
        }
        bitsByEntries.put( entries, b );
      }
      bitsCache.put( path, b );
    }
    return b;
  }

  /** A node inside a rep:policy tree is decided by the node the policy is on. */
  String decidingPath( String path ) {
    if ( isInVersionStore( path ) ) {
      String versionable = versionableOf( readOnly.getTree( path ) );
      return versionable == null ? path : decidingPath( versionable );
    }
    int policy = path.indexOf( "/" + POLICY );
    if ( policy >= 0 && ( path.length() == policy + POLICY.length() + 1
      || path.charAt( policy + POLICY.length() + 1 ) == '/' ) ) {
      return policy == 0 ? PathUtils.ROOT_PATH : path.substring( 0, policy );
    }
    return path;
  }

  static boolean isInVersionStore( String path ) {
    return path.startsWith( VERSION_STORE + "/" );
  }

  /**
   * The versioned node a tree in version storage belongs to: the nearest version history up from it records the
   * versionable's path for this workspace (rep:VersionablePaths), or at least its identifier. Null for the folders
   * above version histories.
   */
  String versionableOf( Tree tree ) {
    for ( Tree t = tree; t != null && t.exists() && !t.isRoot(); t = t.getParent() ) {
      PropertyState type = t.getProperty( "jcr:primaryType" );
      if ( type != null && "nt:versionHistory".equals( type.getValue( Type.NAME ) ) ) {
        return versionableOf( t.getProperty( workspaceName ), t.getProperty( "jcr:versionableUuid" ) );
      }
    }
    return null;
  }

  /** The same, for a version history's node state (Oak walks child permissions with node states). */
  String versionableOf( NodeState history ) {
    PropertyState type = history.getProperty( "jcr:primaryType" );
    if ( type == null || !"nt:versionHistory".equals( type.getValue( Type.NAME ) ) ) {
      return null;
    }
    return versionableOf( history.getProperty( workspaceName ), history.getProperty( "jcr:versionableUuid" ) );
  }

  private String versionableOf( PropertyState path, PropertyState uuid ) {
    if ( path != null ) {
      return path.getValue( Type.STRING );
    }
    if ( uuid != null ) {
      return new org.apache.jackrabbit.oak.plugins.identifier.IdentifierManager( readOnly ).getPath(
        uuid.getValue( Type.STRING ) );
    }
    return null;
  }

  // -------------------------------------------------------------------------------------- input to evaluator

  /** The ACL stored on a node, metadata entry first, or null if the node has none. */
  private PentahoAcl acl( String path ) {
    java.util.Optional<PentahoAcl> cached = aclCache.get( path );
    if ( cached == null ) {
      cached = java.util.Optional.ofNullable( readAcl( path ) );
      aclCache.put( path, cached );
    }
    return cached.orElse( null );
  }

  private PentahoAcl readAcl( String path ) {
    Tree node = readOnly.getTree( path );
    if ( !node.exists() || !node.hasChild( POLICY ) ) {
      return PathUtils.denotesRoot( path ) ? new PentahoAcl( null, false, Collections.emptyList() ) : null;
    }
    List<PentahoAce> stored = new ArrayList<>();
    for ( Tree ace : node.getChild( POLICY ).getChildren() ) {
      PropertyState type = ace.getProperty( "jcr:primaryType" );
      PropertyState principal = ace.getProperty( "rep:principalName" );
      PropertyState privileges = ace.getProperty( "rep:privileges" );
      if ( type == null || principal == null || privileges == null ) {
        continue;
      }
      String typeName = type.getValue( Type.NAME );
      if ( !"rep:GrantACE".equals( typeName ) && !"rep:DenyACE".equals( typeName ) ) {
        continue;
      }
      Set<String> names = new LinkedHashSet<>();
      for ( String n : privileges.getValue( Type.NAMES ) ) {
        names.add( n );
      }
      stored.add( new PentahoAce( principal.getValue( Type.STRING ), "rep:GrantACE".equals( typeName ), names ) );
    }
    return PentahoAcl.fromStoredEntries( stored );
  }

  /** Leaf privileges; names Oak does not know are left out, so they cannot grant anything. */
  private Set<String> expand( Set<String> names ) {
    Set<String> cached = expandCache.get( names );
    if ( cached == null ) {
      cached = Collections.unmodifiableSet( computeExpand( names ) );
      expandCache.put( java.util.Set.copyOf( names ), cached );
    }
    return cached;
  }

  private Set<String> computeExpand( Set<String> names ) {
    Set<String> leaves = new LinkedHashSet<>();
    for ( String n : names ) {
      if ( bitsProvider.getBits( n ).isEmpty() ) {
        continue;
      }
      for ( String leaf : bitsProvider.getAggregatedPrivilegeNames( n ) ) {
        leaves.add( leaf );
      }
    }
    return leaves;
  }

  // ------------------------------------------------------------------------------------------ tree permission

  /** Oak walks the tree with these; each decides by path through the provider. */
  private final class PathPermission implements TreePermission {
    private final String path;

    /** In version storage: the versioned node that decides, once known (null otherwise). */
    private final String versionable;

    /** Worked out once: Oak asks canRead for the node and for each of its properties (CWBA-125 profiling). */
    private final boolean readPath;

    private final boolean acContent;

    PathPermission( String path, String versionable ) {
      this.path = path;
      this.versionable = versionable;
      this.readPath = isReadPath( path );
      this.acContent = versionable == null && !isInVersionStore( path ) && !path.equals( decidingPath( path ) );
    }

    private String decides() {
      return versionable != null ? versionable : path;
    }

    @Override
    public TreePermission getChildPermission( String childName, NodeState childState ) {
      String child = PathUtils.concat( path, childName );
      if ( versionable != null ) {
        return new PathPermission( child, versionable );
      }
      return new PathPermission( child, isInVersionStore( child ) ? versionableOf( childState ) : null );
    }

    @Override
    public boolean canRead() {
      if ( readPath ) {
        return true;
      }
      return isGranted( acContent ? Permissions.READ_ACCESS_CONTROL : Permissions.READ_NODE );
    }

    @Override
    public boolean canRead( PropertyState property ) {
      if ( readPath ) {
        return true;
      }
      return isGranted( acContent ? Permissions.READ_ACCESS_CONTROL : Permissions.READ_PROPERTY );
    }

    @Override
    public boolean canReadAll() {
      return false;
    }

    /** Every property of the node: they are decided by the node (canRead(property) ignores the property). */
    @Override
    public boolean canReadProperties() {
      return canRead( null );
    }

    @Override
    public boolean isGranted( long permissions ) {
      return Permissions.includes( permissions( decides() ), permissions );
    }

    @Override
    public boolean isGranted( long permissions, PropertyState property ) {
      return isGranted( permissions );
    }


  }

  @Override
  public String toString() {
    return "PentahoPermissionProvider[" + user + ", groups=" + groups + "]";
  }

  /** For tests: the evaluator's entries for a path. */
  List<PentahoAce> entries( String path ) {
    return evaluator.entries( path );
  }

}
