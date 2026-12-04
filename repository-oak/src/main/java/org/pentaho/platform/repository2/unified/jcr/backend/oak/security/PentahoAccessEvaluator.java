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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Pentaho's access decisions, independent of the storage engine: a port of {@code PentahoEntryCollector#getEntries}
 * and of the READ/privilege evaluation in {@code PentahoCompiledPermissionsImpl}, as run on Jackrabbit 2
 * (CWBA-120). It reads ACLs through an {@link AclSource}, so Jackrabbit 2 and Oak trees can feed it alike, and the
 * result can be checked against {@code acl-decision-matrix.txt}.
 * <p>
 * For a node, the entries that apply are found as Pentaho does:
 * <ol>
 * <li>the nearest access-controlled node (the node itself or an ancestor) gives the owner;</li>
 * <li>from there, ACLs marked as inheriting are skipped up to the first one that is not: its entries apply;</li>
 * <li>if that ACL is not on the node itself, the first entry granting {@code jcr:removeChildNodes} without
 * {@code jcr:removeNode} also gets {@code jcr:removeNode} (write on a folder lets you delete what is in it);</li>
 * <li>if the node's own ACL does not inherit, the add/remove-child privileges of the nearest non-inheriting ancestor
 * apply too, so the folder's permissions over its children still count;</li>
 * <li>the owner gets {@code jcr:all}, if the owner still exists;</li>
 * <li>magic ACEs (logical roles; step 2) are added by a {@link MagicAceSource}.</li>
 * </ol>
 * Entries for the same principal and kind are merged, as {@code ACLTemplate} does. A session's privileges are then
 * the user's entries followed by its groups' entries, with the first of an allow and a deny for a privilege winning.
 * <p>
 * Not covered yet: version storage (decided by the versionable node's ACL) and repository-level permissions.
 * One instance serves one session; it caches per path and is not thread-safe.
 */
public final class PentahoAccessEvaluator {

  public static final String ROOT = "/";

  static final String ADD_CHILD_NODES = "jcr:addChildNodes";

  static final String REMOVE_CHILD_NODES = "jcr:removeChildNodes";

  static final String REMOVE_NODE = "jcr:removeNode";

  /** Where ACLs come from. */
  public interface AclSource {
    /** @return the ACL stored on the node at this path, or null if the node has none (the root always has one) */
    PentahoAcl acl( String path );
  }

  /** Turns privilege names, aggregates included, into the set of leaf privileges they cover. */
  public interface PrivilegeExpander {
    Set<String> expand( Set<String> privilegeNames );
  }

  /** Extra entries computed per session (Pentaho's magic ACEs). */
  public interface MagicAceSource {
    MagicAceSource NONE = ( path, owner ) -> Collections.emptyList();

    /**
     * @param path  the path of the ACL the entries are added to
     * @param owner the owner of the node being decided on, or null
     */
    List<PentahoAce> magicAces( String path, String owner );

    /**
     * What the entries currently depend on (compared by identity), or null if nothing changes them: decisions made
     * for another value are stale. Jackrabbit 2 took magic ACEs from the thread's current Spring Security
     * authentication (PentahoEntryCollector#getRuntimeRoleNames), which can change while a session is in use
     * (SecurityHelper#runAsSystem with a session already bound to the thread).
     */
    default Object version() {
      return null;
    }
  }

  private final AclSource acls;

  private final PrivilegeExpander privileges;

  private final Predicate<String> principalExists;

  private final UnaryOperator<String> ownerPrincipal;

  private final MagicAceSource magic;

  private final Set<String> all;

  /**
   * Most paths the per-path caches below keep (review of #24). A walk revisits paths, so a limit below the number of
   * files it covers makes every walk rebuild every path's entries: at 50,000, the 500k-object walks went from 252/150/
   * 140 s to 339/257/210 s. Most values are a shared list, so an entry costs about 120 bytes (measured: 59 MB for
   * 500,000 paths), and a full walk by one long-lived session holds at most about 120 MB until its next refresh.
   */
  static final int PATH_CACHE_LIMIT = 1_000_000;

  private final Map<String, List<PentahoAce>> entriesCache =
    PentahoPermissionProvider.boundedCache( PATH_CACHE_LIMIT );

  /**
   * The entries of nodes that take their entries from an ancestor's ACL, by that ACL's path and the owner (CWBA-125).
   * They depend on nothing else, so the files of one folder share a list, and a tree walk builds it once per folder
   * and owner instead of once per file.
   */
  private final Map<String, List<PentahoAce>> inheritedCache = PentahoPermissionProvider.boundedCache();

  /** How many of a path's entries come from ACLs stored on the path itself (the rest are folded-in ancestor ones). */
  private final Map<String, Integer> localCount = PentahoPermissionProvider.boundedCache( PATH_CACHE_LIMIT );

  /**
   * @param principalExists whether a principal is still known; the owner's entry is skipped otherwise, as before
   * @param ownerPrincipal  the principal name the owner's entry is made for (Pentaho tenant-qualifies the owner's
   *                        name: {@code JcrTenantUtils.getTenantedUser})
   */
  public PentahoAccessEvaluator( AclSource acls, PrivilegeExpander privileges, Predicate<String> principalExists,
                                 UnaryOperator<String> ownerPrincipal, MagicAceSource magic ) {
    this.acls = acls;
    this.privileges = privileges;
    this.principalExists = principalExists;
    this.ownerPrincipal = ownerPrincipal == null ? UnaryOperator.identity() : ownerPrincipal;
    this.magic = magic == null ? MagicAceSource.NONE : magic;
    this.all = privileges.expand( Collections.singleton( "jcr:all" ) );
  }

  /**
   * The privileges a session has on a node.
   *
   * @param path       the node's path
   * @param user       the session's user principal name
   * @param groups     the session's group (role) principal names
   * @return leaf privilege names
   */
  public Set<String> privileges( String path, String user, Set<String> groups ) {
    return evaluate( entries( path ), user, groups );
  }

  /**
   * The privileges granted by entries stored on the node itself, if it is a Pentaho node (its ACL has metadata) that
   * does not inherit; otherwise none. Jackrabbit 2 counted these as rights on the parent too
   * ({@code isLocalAndDoesNotInheritPermissions} in PentahoCompiledPermissionsImpl#buildResult): the owner of such a
   * node may remove it without rights on the folder it is in.
   */
  public Set<String> localPrivilegesOfNonInheritingNode( String path, String user, Set<String> groups ) {
    PentahoAcl own = acls.acl( path );
    if ( own == null || own.getOwner() == null || own.isEntriesInheriting() ) {
      return Collections.emptySet();
    }
    List<PentahoAce> entries = entries( path );
    Integer local = localCount.get( path );
    if ( local == null ) { // evicted since: work it out again
      entriesCache.remove( path );
      entries = entries( path );
      local = localCount.get( path );
    }
    return evaluate( entries.subList( 0, local ), user, groups );
  }

  /** The privileges the given entries grant a session (see {@link #privileges}). */
  static Set<String> evaluate( List<PentahoAce> entries, String user, Set<String> groups ) {
    Set<String> allow = new LinkedHashSet<>();
    Set<String> deny = new LinkedHashSet<>();
    // the user's own entries are evaluated before its groups'
    for ( PentahoAce ace : entries ) {
      if ( ace.getPrincipal().equals( user ) ) {
        apply( ace, allow, deny );
      }
    }
    for ( PentahoAce ace : entries ) {
      if ( !ace.getPrincipal().equals( user ) && groups.contains( ace.getPrincipal() ) ) {
        apply( ace, allow, deny );
      }
    }
    return allow;
  }

  private static void apply( PentahoAce ace, Set<String> allow, Set<String> deny ) {
    for ( String p : ace.getPrivileges() ) {
      if ( ace.isAllow() ) {
        if ( !deny.contains( p ) ) {
          allow.add( p );
        }
      } else if ( !allow.contains( p ) ) {
        deny.add( p );
      }
    }
  }

  /** The entries that apply to a node, in evaluation order (PentahoEntryCollector#getEntries). */
  public List<PentahoAce> entries( String path ) {
    List<PentahoAce> cached = entriesCache.get( path );
    if ( cached != null ) {
      return cached;
    }
    String firstAccessControlled = findAccessControlled( path );
    String owner = acls.acl( firstAccessControlled ).getOwner();
    String nonInheriting = findNonInheriting( firstAccessControlled );
    if ( !nonInheriting.equals( path ) ) {
      // everything below depends on these three only
      String key = nonInheriting + '\n' + firstAccessControlled.equals( nonInheriting ) + '\n'
        + ( owner == null ? "\u0000" : owner );
      List<PentahoAce> shared = inheritedCache.get( key );
      if ( shared == null ) {
        shared = buildEntries( path, firstAccessControlled, owner, nonInheriting );
        inheritedCache.put( key, shared );
      }
      localCount.put( path, 0 );
      entriesCache.put( path, shared );
      return shared;
    }
    List<PentahoAce> result = buildEntries( path, firstAccessControlled, owner, nonInheriting );
    entriesCache.put( path, result );
    return result;
  }

  private List<PentahoAce> buildEntries( String path, String firstAccessControlled, String owner,
                                         String nonInheriting ) {

    MergedAcl acl = new MergedAcl();
    for ( PentahoAce ace : acls.acl( nonInheriting ).getEntries() ) {
      acl.add( ace.getPrincipal(), ace.isAllow(), privileges.expand( ace.getPrivileges() ) );
    }

    // inherited write on the folder: delete the node itself (only the first such entry, as before)
    if ( !nonInheriting.equals( path ) ) {
      for ( MergedAcl.Entry e : acl.entries() ) {
        if ( e.privileges.contains( REMOVE_CHILD_NODES ) && !e.privileges.contains( REMOVE_NODE ) ) {
          acl.add( e.principal, true, Collections.singleton( REMOVE_NODE ) );
          break;
        }
      }
    }

    // the node does not inherit: its parent folder's child privileges still apply to it
    List<PentahoAce> ancestorAces = Collections.emptyList();
    if ( firstAccessControlled.equals( nonInheriting ) && !ROOT.equals( nonInheriting ) ) {
      ancestorAces = relevantAncestorAces( findNonInheriting( parent( nonInheriting ) ) );
    }

    if ( owner != null && principalExists.test( owner ) ) {
      acl.add( ownerPrincipal.apply( owner ), true, all );
    }
    for ( PentahoAce ace : magic.magicAces( nonInheriting, owner ) ) {
      acl.add( ace.getPrincipal(), ace.isAllow(), privileges.expand( ace.getPrivileges() ) );
    }

    List<PentahoAce> result = new ArrayList<>( acl.toAces() );
    // entries from the ACL on this very node are "local" only if that ACL is the node's own
    localCount.put( path, nonInheriting.equals( path ) ? result.size() : 0 );
    result.addAll( ancestorAces );
    return Collections.unmodifiableList( result );
  }

  /** PentahoEntryCollector#getRelevantAncestorAces: each principal's add/remove-child privileges on the ancestor. */
  private List<PentahoAce> relevantAncestorAces( String ancestor ) {
    MergedAcl relevant = new MergedAcl();
    for ( PentahoAce ace : entries( ancestor ) ) {
      Set<String> childPrivileges = new LinkedHashSet<>();
      if ( ace.getPrivileges().contains( ADD_CHILD_NODES ) ) {
        childPrivileges.add( ADD_CHILD_NODES );
      }
      if ( ace.getPrivileges().contains( REMOVE_CHILD_NODES ) ) {
        childPrivileges.add( REMOVE_CHILD_NODES );
      }
      if ( !childPrivileges.isEmpty() ) {
        relevant.add( ace.getPrincipal(), ace.isAllow(), childPrivileges );
      }
    }
    return relevant.toAces();
  }

  /** The node itself or its nearest ancestor that has an ACL. */
  String findAccessControlled( String path ) {
    String p = path;
    while ( acls.acl( p ) == null ) {
      if ( ROOT.equals( p ) ) {
        throw new IllegalStateException( "The root node has no ACL" );
      }
      p = parent( p );
    }
    return p;
  }

  /** From the given node up, the first access-controlled node whose ACL does not inherit. */
  String findNonInheriting( String path ) {
    String p = findAccessControlled( path );
    while ( acls.acl( p ).isEntriesInheriting() && !ROOT.equals( p ) ) {
      p = findAccessControlled( parent( p ) );
    }
    return p;
  }

  static String parent( String path ) {
    int slash = path.lastIndexOf( '/' );
    return slash <= 0 ? ROOT : path.substring( 0, slash );
  }

  /** ACLTemplate's merge: one entry per principal and kind, privileges added in place. */
  private static final class MergedAcl {
    private static final class Entry {
      final String principal;
      final boolean allow;
      final Set<String> privileges = new LinkedHashSet<>();

      Entry( String principal, boolean allow ) {
        this.principal = principal;
        this.allow = allow;
      }
    }

    private final List<Entry> entries = new ArrayList<>();

    void add( String principal, boolean allow, Set<String> privileges ) {
      for ( Entry e : entries ) {
        if ( e.principal.equals( principal ) && e.allow == allow ) {
          e.privileges.addAll( privileges );
          return;
        }
      }
      Entry e = new Entry( principal, allow );
      e.privileges.addAll( privileges );
      entries.add( e );
    }

    List<Entry> entries() {
      return entries;
    }

    List<PentahoAce> toAces() {
      List<PentahoAce> aces = new ArrayList<>( entries.size() );
      for ( Entry e : entries ) {
        aces.add( new PentahoAce( e.principal, e.allow, e.privileges ) );
      }
      return aces;
    }
  }
}
