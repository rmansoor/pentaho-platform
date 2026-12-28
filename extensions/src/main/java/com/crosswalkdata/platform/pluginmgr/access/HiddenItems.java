/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.access;

import org.pentaho.helix.plugins.manifest.Manifest.Action;
import org.pentaho.helix.plugins.manifest.Manifest.ItemKind;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * What the console hides for a user (CWBA-1131, design 5a): only what is hidden, so an item of a new plugin needs no
 * console change. Every entry comes from what the plugins' manifests declare, or from a plugin that is not installed;
 * nothing here names a plugin. The console's hiding is for comfort: the server refuses the same things
 * ({@link PluginAccessFilter}).
 * <ul>
 *   <li>{@code menus}, {@code adminTabs}: guarded items whose {@code view} the user lacks;</li>
 *   <li>{@code newItems}, by plugin id: the plugin's New items, when the user lacks what changing anything through the
 *   plugin's declared paths needs, or the plugin is not installed. A New item whose plugin declares no path guard
 *   stays shown;</li>
 *   <li>{@code contentTypes}, by type: {@code view}, {@code run}, {@code edit} for a guarded type the user can't fully
 *   use, and every type of a plugin that is not installed (all false; an administrator still sees the files, to move
 *   or clean them up). Scheduling a file needs {@code run}.</li>
 * </ul>
 * {@code reason} is {@code permission} or {@code not-installed}.
 */
public final class HiddenItems {

  public static final String PERMISSION = "permission";
  public static final String NOT_INSTALLED = "not-installed";

  private HiddenItems() {
  }

  /**
   * @param rules         the loaded plugins' guards
   * @param closed        the file types of plugins that are not installed ({@link PluginAccess#closed()})
   * @param holds         whether the user holds a permission
   * @param locale        for the permissions' labels
   */
  public static Map<String, Object> of( AccessRules rules, Map<String, PluginAccess.Closed> closed,
                                        Predicate<String> holds, Locale locale ) {
    boolean administrator = holds.test( PluginAccess.ADMINISTRATOR );
    List<Map<String, Object>> menus = new ArrayList<>();
    List<Map<String, Object>> adminTabs = new ArrayList<>();
    for ( AccessRules.Item item : rules.items() ) {
      Optional<String> missing = missing( rules.forItem( item, Action.VIEW ), holds );
      if ( missing.isPresent() ) {
        ( item.kind() == ItemKind.MENU ? menus : adminTabs ).add(
          entry( item.id(), item.plugin(), missing.get(), rules, locale ) );
      }
    }

    Map<String, Map<String, Object>> newItems = new TreeMap<>();
    for ( String plugin : rules.routePlugins() ) {
      missing( rules.forPlugin( plugin, "POST" ), holds ).ifPresent( p ->
        newItems.put( plugin, entry( plugin, plugin, p, rules, locale ) ) );
    }

    Map<String, Map<String, Object>> types = new TreeMap<>();
    for ( Map.Entry<String, String> t : rules.typeOwners().entrySet() ) {
      String type = t.getKey();
      Optional<String> view = missing( rules.forFile( "x." + type, Action.VIEW ), holds );
      Optional<String> run = missing( rules.forFile( "x." + type, Action.RUN ), holds );
      Optional<String> edit = missing( rules.forFile( "x." + type, Action.EDIT ), holds );
      if ( view.isPresent() || run.isPresent() || edit.isPresent() ) {
        String first = view.or( () -> run ).orElseGet( edit::get );
        Map<String, Object> e = new LinkedHashMap<>();
        e.put( "view", view.isEmpty() );
        e.put( "run", run.isEmpty() );
        e.put( "edit", edit.isEmpty() );
        e.putAll( entry( null, t.getValue(), first, rules, locale ) );
        e.remove( "id" );
        types.put( type, e );
      }
    }
    for ( PluginAccess.Closed c : closed.values() ) {
      Map<String, Object> e = new LinkedHashMap<>();
      e.put( "view", administrator );
      e.put( "run", false );
      e.put( "edit", false );
      e.put( "reason", NOT_INSTALLED );
      e.put( "plugin", c.plugin() );
      e.put( "name", c.name() );
      types.put( c.type(), e ); // not installed wins over a permission: nobody can use it
      Map<String, Object> n = new LinkedHashMap<>();
      n.put( "id", c.plugin() );
      n.put( "reason", NOT_INSTALLED );
      n.put( "plugin", c.plugin() );
      n.put( "name", c.name() );
      newItems.put( c.plugin(), n );
    }

    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "menus", menus );
    out.put( "newItems", new ArrayList<>( newItems.values() ) );
    out.put( "adminTabs", adminTabs );
    out.put( "contentTypes", types );
    return out;
  }

  private static Optional<String> missing( Optional<AccessRules.Need> need, Predicate<String> holds ) {
    return need.flatMap( n -> n.permissions().stream().sorted().filter( p -> !holds.test( p ) ).findFirst() );
  }

  private static Map<String, Object> entry( String id, String plugin, String permission, AccessRules rules,
                                            Locale locale ) {
    Map<String, Object> e = new LinkedHashMap<>();
    if ( id != null ) {
      e.put( "id", id );
    }
    e.put( "reason", PERMISSION );
    e.put( "plugin", plugin );
    e.put( "permission", permission );
    e.put( "label", rules.label( permission, locale ) );
    return e;
  }
}
