/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pluginmgr;

import org.pentaho.platform.api.engine.IPlatformPlugin;
import org.pentaho.platform.api.engine.PlatformPluginRegistrationException;
import org.pentaho.platform.plugin.services.messages.Messages;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * The rules for a plugin that requires other plugins ({@code <requires-plugin id=".."/>}, CWBA-988), shared by the
 * plugin managers: the load order, which plugins are refused, and the parent of a plugin's class loader. An optional
 * requirement ({@code optional="true"}, CWBA-1089) counts like a required one when that plugin loads, and is skipped
 * when it is not installed or not loaded; a cycle through it is still refused.
 */
final class PluginRequirements {

  private PluginRequirements() {
  }

  static List<String> requiredPluginIds( IPlatformPlugin plugin ) {
    return plugin instanceof PlatformPlugin ? ( (PlatformPlugin) plugin ).getRequiredPluginIds()
      : Collections.<String>emptyList();
  }

  static boolean isOptional( IPlatformPlugin plugin, String requiredId ) {
    return plugin instanceof PlatformPlugin && ( (PlatformPlugin) plugin ).isOptionalRequiredPlugin( requiredId );
  }

  static String skipped( String pluginId, String requiredId ) {
    return Messages.getInstance().getString( "PluginManager.OPTIONAL_PLUGIN_SKIPPED", pluginId, requiredId ); //$NON-NLS-1$
  }

  /**
   * Puts the plugins in load order: a plugin comes after every plugin it requires; otherwise the order is kept. A plugin
   * is left out when a required plugin is not installed, when it is part of a cycle of requirements, or when a plugin it
   * requires is left out. A second plugin with an id already seen, and a plugin without an id, stay in the list so
   * registration reports them.
   *
   * @param refused told the id and the message of each plugin left out
   */
  static List<IPlatformPlugin> order( List<IPlatformPlugin> plugins, BiConsumer<String, String> refused ) {
    return order( plugins, refused, ( id, msg ) -> { } );
  }

  /**
   * As {@link #order(List, BiConsumer)}; an optional requirement that is not installed, or that is left out itself, is
   * skipped and the plugin stays.
   *
   * @param skipped told the id of the plugin and the message, for each optional requirement skipped
   */
  static List<IPlatformPlugin> order( List<IPlatformPlugin> plugins, BiConsumer<String, String> refused,
                                      BiConsumer<String, String> skipped ) {
    Map<String, IPlatformPlugin> byId = new LinkedHashMap<>();
    for ( IPlatformPlugin plugin : plugins ) {
      if ( plugin.getId() != null ) {
        byId.putIfAbsent( plugin.getId(), plugin );
      }
    }
    Walk walk = new Walk( byId, refused, skipped );
    for ( IPlatformPlugin plugin : plugins ) {
      if ( plugin.getId() == null ) {
        walk.ordered.add( plugin ); // registration reports the missing id
      } else if ( byId.get( plugin.getId() ) != plugin ) {
        // a second plugin with the same id: kept unless the first was refused, so registration reports the clash
        if ( !walk.refusedIds.contains( plugin.getId() ) ) {
          walk.ordered.add( plugin );
        }
      } else {
        walk.visit( plugin );
      }
    }
    return walk.ordered;
  }

  private static final class Walk {
    private final Map<String, IPlatformPlugin> byId;
    private final BiConsumer<String, String> refused;
    private final BiConsumer<String, String> skipped;
    private final List<IPlatformPlugin> ordered = new ArrayList<>();
    private final Set<String> visited = new HashSet<>();
    private final Set<String> refusedIds = new HashSet<>();
    private final Set<String> path = new LinkedHashSet<>();

    Walk( Map<String, IPlatformPlugin> byId, BiConsumer<String, String> refused, BiConsumer<String, String> skipped ) {
      this.byId = byId;
      this.refused = refused;
      this.skipped = skipped;
    }

    private void refuse( String id, String msg ) {
      if ( refusedIds.add( id ) ) {
        refused.accept( id, msg );
      }
    }

    boolean visit( IPlatformPlugin plugin ) {
      String id = plugin.getId();
      if ( path.contains( id ) ) {
        // a cycle: every plugin from the first visit of id on is refused
        List<String> cycle = new ArrayList<>( path );
        cycle = new ArrayList<>( cycle.subList( cycle.indexOf( id ), cycle.size() ) );
        List<String> shown = new ArrayList<>( cycle );
        shown.add( id );
        String msg = Messages.getInstance().getErrorString( "PluginManager.ERROR_0032_REQUIRED_PLUGIN_CYCLE", //$NON-NLS-1$
          String.join( " -> ", shown ) ); //$NON-NLS-1$
        for ( String member : cycle ) {
          refuse( member, msg );
        }
        return false;
      }
      if ( visited.contains( id ) ) {
        return !refusedIds.contains( id );
      }
      path.add( id );
      boolean loadable = true;
      for ( String requiredId : requiredPluginIds( plugin ) ) {
        IPlatformPlugin required = byId.get( requiredId );
        if ( required == null || !visit( required ) ) {
          if ( refusedIds.contains( id ) ) {
            loadable = false; // in a cycle, through an optional requirement too
          } else if ( isOptional( plugin, requiredId ) ) {
            skipped.accept( id, skipped( id, requiredId ) );
          } else {
            loadable = false;
            refuse( id, missing( id, requiredId ) );
          }
        }
      }
      path.remove( id );
      visited.add( id );
      if ( loadable && !refusedIds.contains( id ) ) {
        ordered.add( plugin );
        return true;
      }
      return false;
    }
  }

  static String missing( String pluginId, String requiredId ) {
    return Messages.getInstance().getErrorString( "PluginManager.ERROR_0031_REQUIRED_PLUGIN_MISSING", //$NON-NLS-1$
      pluginId, requiredId );
  }

  /**
   * Refuses a plugin when a plugin it requires failed to load.
   *
   * @return the messages for the optional requirements that failed to load, which the plugin loads without
   */
  static List<String> assertRequiredPluginsLoaded( IPlatformPlugin plugin, Set<String> failedPluginIds )
    throws PlatformPluginRegistrationException {
    List<String> skippedOptional = new ArrayList<>();
    for ( String requiredId : requiredPluginIds( plugin ) ) {
      if ( failedPluginIds.contains( requiredId ) ) {
        if ( !isOptional( plugin, requiredId ) ) {
          throw new PlatformPluginRegistrationException( missing( plugin.getId(), requiredId ) );
        }
        skippedOptional.add( skipped( plugin.getId(), requiredId ) );
      }
    }
    return skippedOptional;
  }

  /**
   * The parent of a plugin's class loader: the web application's class loader, or the loader of the required plugin (the
   * loaders of the required plugins, tried in the order declared, then the web application, when there are several). An
   * optional requirement without a loader (not installed or not loaded) is left out.
   *
   * @param loaderOf the class loader of an already loaded plugin by id, or null
   */
  static ClassLoader parentLoader( IPlatformPlugin plugin, ClassLoader webApplicationLoader,
                                   Function<String, ClassLoader> loaderOf ) throws PlatformPluginRegistrationException {
    List<String> requiredIds = requiredPluginIds( plugin );
    if ( requiredIds.isEmpty() ) {
      return webApplicationLoader;
    }
    List<ClassLoader> required = new ArrayList<>();
    for ( String requiredId : requiredIds ) {
      ClassLoader loader = loaderOf.apply( requiredId );
      if ( loader == null ) {
        if ( isOptional( plugin, requiredId ) ) {
          continue;
        }
        throw new PlatformPluginRegistrationException( missing( plugin.getId(), requiredId ) );
      }
      required.add( loader );
    }
    if ( required.isEmpty() ) {
      return webApplicationLoader;
    }
    return required.size() == 1 ? required.get( 0 ) : new RequiredPluginsClassLoader( webApplicationLoader, required );
  }
}
