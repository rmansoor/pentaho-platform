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
 * plugin managers: the load order, which plugins are refused, and the parent of a plugin's class loader.
 */
final class PluginRequirements {

  private PluginRequirements() {
  }

  static List<String> requiredPluginIds( IPlatformPlugin plugin ) {
    return plugin instanceof PlatformPlugin ? ( (PlatformPlugin) plugin ).getRequiredPluginIds()
      : Collections.<String>emptyList();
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
    Map<String, IPlatformPlugin> byId = new LinkedHashMap<>();
    for ( IPlatformPlugin plugin : plugins ) {
      if ( plugin.getId() != null ) {
        byId.putIfAbsent( plugin.getId(), plugin );
      }
    }
    Walk walk = new Walk( byId, refused );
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
    private final List<IPlatformPlugin> ordered = new ArrayList<>();
    private final Set<String> visited = new HashSet<>();
    private final Set<String> refusedIds = new HashSet<>();
    private final Set<String> path = new LinkedHashSet<>();

    Walk( Map<String, IPlatformPlugin> byId, BiConsumer<String, String> refused ) {
      this.byId = byId;
      this.refused = refused;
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
          loadable = false;
          if ( !refusedIds.contains( id ) ) {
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

  /** Refuses a plugin when a plugin it requires failed to load. */
  static void assertRequiredPluginsLoaded( IPlatformPlugin plugin, Set<String> failedPluginIds )
    throws PlatformPluginRegistrationException {
    for ( String requiredId : requiredPluginIds( plugin ) ) {
      if ( failedPluginIds.contains( requiredId ) ) {
        throw new PlatformPluginRegistrationException( missing( plugin.getId(), requiredId ) );
      }
    }
  }

  /**
   * The parent of a plugin's class loader: the web application's class loader, or the loader of the required plugin (the
   * loaders of the required plugins, tried in the order declared, then the web application, when there are several).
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
        throw new PlatformPluginRegistrationException( missing( plugin.getId(), requiredId ) );
      }
      required.add( loader );
    }
    return required.size() == 1 ? required.get( 0 ) : new RequiredPluginsClassLoader( webApplicationLoader, required );
  }
}
