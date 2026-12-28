/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.permissions;

import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.platform.api.engine.IAuthorizationAction;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.engine.IPluginManagerListener;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.objfac.references.SingletonPentahoObjectReference;
import org.pentaho.platform.engine.core.system.objfac.spring.Const;
import org.pentaho.platform.plugin.services.pluginmgr.manager.LoadedPlugins;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Publishes the permissions of the plugins that loaded as authorization actions (CWBA-1114), at every
 * plugin load, before the platform's action list is refreshed ({@link #onAfterPluginsLoaded()} runs before every
 * {@code onReload}). Each action is tagged with its plugin's id as publisher. An id that is the name of a server
 * action is never published (staging refuses such a plugin; this keeps it out also when it was installed by hand).
 * No plugin code is involved: the manifest is the source.
 */
public class PluginPermissionRegistrar implements IPluginManagerListener {

  private static final Logger log = LoggerFactory.getLogger( PluginPermissionRegistrar.class );

  private final Supplier<Path> system;
  private final Supplier<Collection<String>> loaded;
  private final List<IPentahoObjectRegistration> registrations = new ArrayList<>();
  private volatile List<PluginPermissionAction> published = List.of();
  private volatile List<Manifest> present = List.of();
  private volatile List<Manifest> absent = List.of();

  /** The Spring bean: listens to the platform's plugin manager, reads the solution's system folder. */
  public PluginPermissionRegistrar( IPluginManager pluginManager ) {
    this( pluginManager,
      () -> Paths.get( PentahoSystem.getApplicationContext().getSolutionPath( "system" ) ),
      () -> LoadedPlugins.of( pluginManager ) );
  }

  PluginPermissionRegistrar( IPluginManager pluginManager, Supplier<Path> system,
                             Supplier<Collection<String>> loaded ) {
    this.system = system;
    this.loaded = loaded;
    if ( pluginManager != null ) {
      pluginManager.addPluginManagerListener( this );
    }
  }

  @Override
  public synchronized void onAfterPluginsLoaded() {
    try {
      Path s = system.get();
      Collection<String> running = loaded.get();
      present = PluginPermissions.loaded( s, running );
      absent = PluginPermissions.notLoaded( s, running );
      publish( PluginPermissions.active( s, running ) );
    } catch ( RuntimeException e ) {
      // never stops the start; the plugins' permissions are then held by nobody
      log.error( "Plugin Manager: the plugins' permissions could not be published", e );
    }
  }

  @Override
  public void onReload() {
    // published in onAfterPluginsLoaded, before the action list is read again
  }

  /** The plugin permissions published now. */
  public List<PluginPermissionAction> published() {
    return published;
  }

  /** The manifests of the plugins that loaded at the last plugin load. */
  public List<Manifest> present() {
    return present;
  }

  /** The manifests of the server plugins on this server that didn't load at the last plugin load (CWBA-1116). */
  public List<Manifest> absent() {
    return absent;
  }

  synchronized void publish( Map<String, PluginPermissions.Declared> declared ) {
    registrations.forEach( IPentahoObjectRegistration::remove );
    registrations.clear();
    Set<String> builtIn = serverActionNames();
    List<PluginPermissionAction> out = new ArrayList<>();
    for ( PluginPermissions.Declared d : declared.values() ) {
      String id = d.permission().id();
      if ( builtIn.contains( id ) ) {
        log.error( "Plugin Manager: {} declares the permission {}, which is one of the server's own; it is ignored",
          d.pluginId(), id );
        continue;
      }
      PluginPermissionAction action = new PluginPermissionAction( d.pluginId(), d.pluginName(), d.permission() );
      registrations.add( PentahoSystem.registerReference(
        new SingletonPentahoObjectReference.Builder<IAuthorizationAction>( IAuthorizationAction.class )
          .object( action )
          .attributes( Map.of( Const.PUBLISHER_PLUGIN_ID_ATTRIBUTE, d.pluginId() ) )
          .build() ) );
      out.add( action );
    }
    published = List.copyOf( out );
    if ( !out.isEmpty() ) {
      log.info( "Plugin Manager: plugin permissions published: {}",
        out.stream().map( PluginPermissionAction::toString ).collect( Collectors.joining( ", " ) ) );
    }
  }

  /** The names of the actions that are not plugin permissions: the server's own and those of plugin.xml beans. */
  public static Set<String> serverActionNames() {
    Collection<IAuthorizationAction> all = PentahoSystem.getAll( IAuthorizationAction.class );
    if ( all == null ) {
      return Set.of();
    }
    return all.stream()
      .filter( a -> a != null && !( a instanceof PluginPermissionAction ) )
      .map( IAuthorizationAction::getName )
      .collect( Collectors.toUnmodifiableSet() );
  }
}
