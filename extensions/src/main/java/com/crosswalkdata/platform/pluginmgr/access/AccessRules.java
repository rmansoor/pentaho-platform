/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.access;

import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.manifest.Manifest.Action;
import org.pentaho.helix.plugins.manifest.Manifest.Guarded;
import org.pentaho.helix.plugins.manifest.Manifest.ItemKind;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The guards of the loaded plugins, indexed (CWBA-1130, design 9043970 section 5): which permissions a request path
 * and a file type need for an action. Built once per plugin load; immutable.
 */
public final class AccessRules {

  /** What something needs: the permissions (all of them), the plugin that guards it, and for which action. */
  public record Need( String plugin, Set<String> permissions, Action action ) {
  }

  /** A guarded REST path of a plugin. */
  record Route( String path, String plugin, Guarded guarded ) {
  }

  /** A guarded console item of a plugin: a menu entry or an Administration tab (CWBA-1131). */
  public record Item( ItemKind kind, String id, String plugin, Guarded guarded ) {
  }

  public static final AccessRules NONE = new AccessRules( List.of() );

  private final List<Route> routes;
  private final Map<String, Route> contentTypes;
  private final Map<String, Manifest.Permission> permissions;
  private final List<Item> items;

  public AccessRules( Collection<Manifest> loaded ) {
    List<Route> r = new ArrayList<>();
    Map<String, Route> types = new HashMap<>();
    Map<String, Manifest.Permission> n = new HashMap<>();
    List<Item> it = new ArrayList<>();
    for ( Manifest m : loaded ) {
      m.permissions().forEach( p -> n.putIfAbsent( p.id(), p ) );
      for ( Guarded g : m.provides().guarded() ) {
        if ( g.guards().isEmpty() ) {
          continue;
        }
        if ( g.kind() == ItemKind.REST_PATH ) {
          String path = trimSlash( g.id() ).toLowerCase( Locale.ROOT );
          if ( path.startsWith( "/" ) ) {
            r.add( new Route( path, m.id(), g ) );
          }
        } else if ( g.kind() == ItemKind.CONTENT_TYPE ) {
          types.putIfAbsent( type( g.id() ), new Route( g.id(), m.id(), g ) );
        } else if ( g.kind() == ItemKind.MENU || g.kind() == ItemKind.ADMIN_TAB ) {
          it.add( new Item( g.kind(), g.id(), m.id(), g ) );
        }
      }
    }
    // the longest path first: the most specific guard wins
    r.sort( Comparator.comparingInt( ( Route x ) -> x.path().length() ).reversed() );
    this.routes = List.copyOf( r );
    this.contentTypes = Map.copyOf( types );
    this.permissions = Map.copyOf( n );
    this.items = List.copyOf( it );
  }

  /** The guarded menu entries and Administration tabs, in manifest order. */
  public List<Item> items() {
    return items;
  }

  /** What doing {@code action} with a guarded console item needs; empty when nothing. */
  public Optional<Need> forItem( Item item, Action action ) {
    Set<String> needed = item.guarded().required( action );
    return needed.isEmpty() ? Optional.empty() : Optional.of( new Need( item.plugin(), needed, action ) );
  }

  /** The plugins that guard a file type, by type (lower case, no dot). */
  public Map<String, String> typeOwners() {
    Map<String, String> out = new java.util.TreeMap<>();
    contentTypes.forEach( ( type, route ) -> out.put( type, route.plugin() ) );
    return out;
  }

  /** The plugins that guard a REST path. */
  public Set<String> routePlugins() {
    Set<String> out = new java.util.TreeSet<>();
    routes.forEach( r -> out.add( r.plugin() ) );
    return out;
  }

  /** The English name of a permission of a loaded plugin; its id when unknown. */
  public String name( String permission ) {
    return label( permission, null );
  }

  /** A permission's label in the locale's language, else English; its id when unknown. */
  public String label( String permission, Locale locale ) {
    Manifest.Permission p = permissions.get( permission );
    return p == null ? permission : p.label( locale );
  }

  /**
   * What a request needs, from the longest guarded path of a plugin it falls under; empty when none guards it. Matched
   * without regard to case: a check that only takes away is safe to match more widely than the servlets do.
   */
  public Optional<Need> forPath( String requestPath, String method ) {
    String path = requestPath.toLowerCase( Locale.ROOT );
    for ( Route route : routes ) {
      if ( path.equals( route.path() ) || path.startsWith( route.path() + "/" ) ) {
        Action action = route.guarded().actionFor( method );
        Set<String> needed = route.guarded().required( action );
        return needed.isEmpty() ? Optional.empty() : Optional.of( new Need( route.plugin(), needed, action ) );
      }
    }
    return Optional.empty();
  }

  /**
   * What a request needs that reaches a plugin by another route than its own guarded paths (CWBA-1130 review): every
   * permission any of the plugin's guarded paths needs for the method's action, so the other routes are never more
   * open than its most guarded path. Empty when the plugin guards no path.
   */
  public Optional<Need> forPlugin( String plugin, String method ) {
    Set<String> all = new java.util.TreeSet<>();
    Action action = null;
    for ( Route route : routes ) {
      if ( route.plugin().equals( plugin ) ) {
        Action a = route.guarded().actionFor( method );
        all.addAll( route.guarded().required( a ) );
        action = action == null || a.ordinal() > action.ordinal() ? a : action;
      }
    }
    return all.isEmpty() ? Optional.empty() : Optional.of( new Need( plugin, Set.copyOf( all ), action ) );
  }

  /** What doing {@code action} with a file of this name needs, by its type; empty when no loaded plugin guards it. */
  public Optional<Need> forFile( String fileName, Action action ) {
    Route route = contentTypes.get( extension( fileName ) );
    if ( route == null ) {
      return Optional.empty();
    }
    Set<String> needed = route.guarded().required( action );
    return needed.isEmpty() ? Optional.empty() : Optional.of( new Need( route.plugin(), needed, action ) );
  }

  /** The guarded file types (lower case, no dot). */
  public Set<String> guardedTypes() {
    return contentTypes.keySet();
  }

  /** True when nothing is guarded: the checks can be skipped. */
  public boolean isEmpty() {
    return routes.isEmpty() && contentTypes.isEmpty() && items.isEmpty();
  }

  /** A file's type: what follows its last dot, lower case; "" for none. */
  public static String extension( String fileName ) {
    if ( fileName == null ) {
      return "";
    }
    String name = fileName.substring( Math.max( fileName.lastIndexOf( '/' ), fileName.lastIndexOf( ':' ) ) + 1 );
    int dot = name.lastIndexOf( '.' );
    return dot < 0 ? "" : name.substring( dot + 1 ).toLowerCase( Locale.ROOT );
  }

  private static String type( String id ) {
    String t = id.startsWith( "." ) ? id.substring( 1 ) : id;
    return t.toLowerCase( Locale.ROOT );
  }

  private static String trimSlash( String path ) {
    String p = path.trim();
    while ( p.length() > 1 && p.endsWith( "/" ) ) {
      p = p.substring( 0, p.length() - 1 );
    }
    return p;
  }
}
