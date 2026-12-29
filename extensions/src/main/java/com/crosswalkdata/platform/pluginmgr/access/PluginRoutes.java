/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.access;

import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.engine.IServiceManager;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.util.Locale;
import java.util.Optional;

/**
 * The other ways into a plugin than {@code /plugin/<id>/…} (CWBA-1130 review), so a plugin's guards hold whichever
 * servlet a request takes. Each answers the plugin and the rest of the path, which is then checked as
 * {@code /plugin/<id>/<rest>}:
 * <ul>
 *   <li>{@code /content/<…>} (GenericServlet): a plugin's static file or content generator, as the servlet finds
 *   it: the plugin serving that path, else the plugin that holds a bean of that id;</li>
 *   <li>{@code /api/repos/<pluginId>/<…>}: the content-generator RPC route of RepositoryResource;</li>
 *   <li>{@code /webservices/plugins/<pluginId>/…} (PentahoPluginWSSpringServlet);</li>
 *   <li>{@code /gwtrpc/…/<service>} (GwtRpcPluginProxyServlet): the plugin whose class loader holds the service;</li>
 *   <li>{@code /upload/<bean>} (PluggableUploadFileServlet): the plugin that holds the upload bean.</li>
 * </ul>
 * Not plugin routes: {@code /ws/gwt/*} and the rest of {@code /webservices/*} serve the server's own beans
 * (SystemGwtRpc, pentahoServices.spring.xml), never a plugin's.
 */
public class PluginRoutes {

  /** What the server knows about plugins, as the servlets above ask it. */
  public interface Lookup {
    /** The plugin serving a path (IPluginManager.getServicePlugin); null when none. */
    String servicePlugin( String path );

    /** The plugin that holds a bean of this id; null when none. */
    String beanOwner( String beanId );

    /** The plugin a GWT-RPC service of this id comes from; null when none. */
    String gwtServiceOwner( String serviceId );

    /** True for the id of a registered plugin. */
    boolean isPlugin( String id );
  }

  /** A request that reaches a plugin: which, and the rest of its path. */
  public record Route( String plugin, String rest ) {
    /** The address it would have under {@code /plugin/}. */
    public String asPluginPath() {
      return "/plugin/" + plugin + ( rest.isEmpty() ? "" : "/" + rest );
    }
  }

  private final Lookup lookup;

  public PluginRoutes( Lookup lookup ) {
    this.lookup = lookup;
  }

  /** The plugin a (normalised) path reaches by another route than {@code /plugin/}; empty for none. */
  public Optional<Route> resolve( String path ) {
    try {
      return Optional.ofNullable( route( path ) );
    } catch ( RuntimeException e ) {
      throw new IllegalStateException( "the plugin behind " + path + " can't be found", e );
    }
  }

  private Route route( String path ) {
    String lower = path.toLowerCase( Locale.ROOT );
    if ( lower.startsWith( "/content/" ) ) {
      String info = path.substring( "/content".length() );
      String first = segment( info, 0 );
      String plugin = lookup.servicePlugin( info );
      if ( plugin == null && !first.isEmpty() ) {
        plugin = lookup.isPlugin( first ) ? first : lookup.beanOwner( first );
      }
      return plugin == null ? null : new Route( plugin, rest( info, first, plugin ) );
    }
    if ( lower.startsWith( "/api/repos/" ) ) {
      String info = path.substring( "/api/repos".length() );
      String first = segment( info, 0 );
      if ( first.isEmpty() || first.startsWith( ":" ) || !lookup.isPlugin( first ) ) {
        return null; // a repository file, handled by its type
      }
      return new Route( first, after( info, 1 ) );
    }
    if ( lower.startsWith( "/webservices/plugins/" ) ) {
      String info = path.substring( "/webservices/plugins".length() );
      String first = segment( info, 0 );
      return first.isEmpty() ? null : new Route( first, after( info, 1 ) );
    }
    if ( lower.startsWith( "/gwtrpc/" ) ) {
      String info = path.substring( "/gwtrpc".length() );
      String service = info.substring( info.lastIndexOf( '/' ) + 1 );
      String plugin = service.isEmpty() ? null : lookup.gwtServiceOwner( service );
      return plugin == null ? null : new Route( plugin, "gwtrpc/" + service );
    }
    if ( lower.startsWith( "/upload/" ) ) {
      String bean = after( path.substring( "/upload".length() ), 0 );
      String plugin = bean.isEmpty() ? null : lookup.beanOwner( bean );
      return plugin == null ? null : new Route( plugin, "upload/" + bean );
    }
    return null;
  }

  /** The rest after the plugin's own first segment, when the path starts with it; else the whole path. */
  private static String rest( String info, String first, String plugin ) {
    return first.equals( plugin ) ? after( info, 1 ) : after( info, 0 );
  }

  /** The n-th segment of "/a/b/c" (0 = a); "" when there is none. */
  private static String segment( String info, int n ) {
    String[] parts = info.startsWith( "/" ) ? info.substring( 1 ).split( "/" ) : info.split( "/" );
    return n < parts.length ? parts[ n ] : "";
  }

  /** What follows the first n segments of "/a/b/c", without a leading slash. */
  private static String after( String info, int n ) {
    String s = info.startsWith( "/" ) ? info.substring( 1 ) : info;
    for ( int i = 0; i < n; i++ ) {
      int slash = s.indexOf( '/' );
      if ( slash < 0 ) {
        return "";
      }
      s = s.substring( slash + 1 );
    }
    return s;
  }

  /** On the server: the plugin manager and the service manager. */
  public static Lookup onThisServer() {
    return new Lookup() {
      private IPluginManager pm() {
        return PentahoSystem.get( IPluginManager.class );
      }

      @Override
      public String servicePlugin( String path ) {
        IPluginManager pm = pm();
        return pm == null ? null : pm.getServicePlugin( path );
      }

      @Override
      public String beanOwner( String beanId ) {
        IPluginManager pm = pm();
        if ( pm == null ) {
          return null;
        }
        for ( String id : pm.getRegisteredPlugins() ) {
          org.springframework.beans.factory.ListableBeanFactory f = pm.getBeanFactory( id );
          if ( f != null && f.containsBean( beanId ) ) {
            return id;
          }
        }
        return null;
      }

      @Override
      public String gwtServiceOwner( String serviceId ) {
        IPluginManager pm = pm();
        IServiceManager services = PentahoSystem.get( IServiceManager.class );
        if ( pm == null || services == null || services.getServiceConfig( "gwt", serviceId ) == null ) {
          return null;
        }
        try {
          Object bean = services.getServiceBean( "gwt", serviceId );
          return bean == null ? null : pm.getPluginIdForClassLoader( bean.getClass().getClassLoader() );
        } catch ( Exception e ) {
          throw new IllegalStateException( e.getMessage(), e );
        }
      }

      @Override
      public boolean isPlugin( String id ) {
        IPluginManager pm = pm();
        return pm != null && pm.getRegisteredPlugins().contains( id );
      }
    };
  }
}
