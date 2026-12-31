/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.access;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.pentaho.platform.engine.core.system.Engines;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.action.mondrian.catalog.IMondrianCatalogService;
import org.pentaho.platform.engine.core.system.Engines.Engine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The one server check for plugin items (CWBA-1130, design 9043970 section 5b; it replaces CWBA-1032's
 * EngineNotInstalledFilter). Mapped to every route into a plugin or an engine: {@code /plugin/*}, {@code /api/*},
 * {@code /kettle/*}, and the others ({@link PluginRoutes}: {@code /content}, {@code /webservices/plugins},
 * {@code /gwtrpc}, {@code /upload}; the Analysis query service; the xaction servlets).
 * For a signed-in user, on the path the servlets will see ({@link RequestPaths}):
 * <ol>
 *   <li>a path that can't be normalised is refused: 400;</li>
 *   <li>an address of an engine that isn't installed answers 404
 *   {@code {"code":"engine-not-installed","engine":"reporting","part":"runtime","message":"This needs the Reporting plugin"}},
 *   as before;</li>
 *   <li>the content of a repository file whose plugin is out (CWBA-1116, fail closed) answers 404 to everyone,
 *   administrators too: {@code engine-not-installed} when the engine's runtime is gone, {@code plugin-unavailable}
 *   when a plugin on the server is turned off or didn't load. An administrator may still see, move, rename, remove and
 *   export such files ({@link PluginAccess#ADMIN_FILE_OPERATIONS});</li>
 *   <li>a guarded address of a loaded plugin, or a repository file of a guarded type, that needs a permission the user
 *   lacks answers 403 {@code {"code":"permission-required","plugin":"…","permission":"…","message":"…"}}, the
 *   message naming the permission's label in the user's language.</li>
 * </ol>
 * A request without a sign-in passes on unchanged, to be refused or served as before, so nobody learns what a server
 * has without signing in.
 */
public class PluginAccessFilter implements Filter {

  public static final String NOT_INSTALLED = "engine-not-installed";
  public static final String PERMISSION_REQUIRED = "permission-required";
  /** CWBA-1116: a file of a plugin on this server that is turned off or didn't load. */
  public static final String PLUGIN_UNAVAILABLE = "plugin-unavailable";

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Logger log = LoggerFactory.getLogger( PluginAccessFilter.class );

  private final Supplier<List<Engines.State>> states;
  private final Supplier<PluginAccess> access;
  private final Supplier<Predicate<String>> holds;
  private final BooleanSupplier queryEngine;

  public PluginAccessFilter() {
    this( Engines::states, PluginAccess::get, PluginAccess::currentUser, PluginAccessFilter::mondrianIsThere );
  }

  PluginAccessFilter( Supplier<List<Engines.State>> states, Supplier<PluginAccess> access,
                      Supplier<Predicate<String>> holds ) {
    this( states, access, holds, () -> true );
  }

  /**
   * @param queryEngine whether the Analysis query engine (Mondrian, which the server itself carries) is there; the
   *                    Analysis query service answers "not installed" only without it, never because the Analysis
   *                    plugin (analytics-studio, the designer) is missing
   */
  PluginAccessFilter( Supplier<List<Engines.State>> states, Supplier<PluginAccess> access,
                      Supplier<Predicate<String>> holds, BooleanSupplier queryEngine ) {
    this.states = states;
    this.access = access;
    this.holds = holds;
    this.queryEngine = queryEngine;
  }

  /** Mondrian's catalog service, which the query service needs; when it can't be asked, the servlet answers itself. */
  private static boolean mondrianIsThere() {
    try {
      return PentahoSystem.get( IMondrianCatalogService.class ) != null;
    } catch ( RuntimeException e ) {
      return true;
    }
  }

  /** What a request needs that isn't installed. */
  static final class Missing {
    final Engine engine;
    final boolean designer;

    Missing( Engine engine, boolean designer ) {
      this.engine = engine;
      this.designer = designer;
    }
  }

  /** What the request at this normalised path needs and lacks of the engines; null for nothing. */
  static Missing missing( String requestPath, List<Engines.State> states ) {
    String path = requestPath.toLowerCase( Locale.ROOT );
    for ( Engines.State state : states ) {
      Engine e = state.engine();
      if ( !state.runtime() ) {
        for ( String plugin : e.runtimePlugins() ) {
          if ( reaches( path, plugin ) ) {
            return new Missing( e, false );
          }
        }
        for ( String plugin : e.designerPlugins() ) {
          if ( reaches( path, plugin ) ) {
            return new Missing( e, false );
          }
        }
        if ( e == Engine.PIPELINES && ( under( path, "/api/pipeline-runs" ) || under( path, "/kettle" )
          || under( path, "/api/helix/pipelines" ) ) ) {
          return new Missing( e, false );
        }
        if ( path.startsWith( "/api/repos/" ) ) {
          String id = path.substring( "/api/repos/".length() );
          int slash = id.indexOf( '/' );
          if ( slash > 0 && Engines.forFile( id.substring( 0, slash ) ) == e ) {
            return new Missing( e, false );
          }
        }
      } else if ( !state.designer() ) {
        for ( String plugin : e.designerPlugins() ) {
          if ( !e.runtimePlugins().contains( plugin ) && reaches( path, plugin ) ) {
            return new Missing( e, true );
          }
        }
      }
    }
    return null;
  }

  /** A path into the plugin by its id: /plugin, /content, /api/repos (content generators), /webservices/plugins. */
  private static boolean reaches( String path, String plugin ) {
    return under( path, "/plugin/" + plugin ) || under( path, "/content/" + plugin )
      || under( path, "/api/repos/" + plugin ) || under( path, "/webservices/plugins/" + plugin );
  }

  private static boolean under( String path, String root ) {
    return path.equals( root ) || path.startsWith( root + "/" );
  }

  /** The English message; the console shows its own, in the user's language. */
  static String message( Missing m ) {
    String name = m.engine.id().substring( 0, 1 ).toUpperCase( Locale.ROOT ) + m.engine.id().substring( 1 );
    return m.designer ? "This needs the " + name + " designer plugin" : "This needs the " + name + " plugin";
  }

  @Override
  public void init( FilterConfig filterConfig ) {
    // nothing to set up
  }

  @Override
  public void doFilter( ServletRequest request, ServletResponse response, FilterChain chain )
    throws IOException, ServletException {
    if ( !( request instanceof HttpServletRequest ) || !isSignedIn() ) {
      chain.doFilter( request, response );
      return;
    }
    HttpServletRequest req = (HttpServletRequest) request;
    HttpServletResponse resp = (HttpServletResponse) response;
    Optional<String> normalised = RequestPaths.normalise( req.getRequestURI(), req.getContextPath() );
    if ( normalised.isEmpty() ) {
      Map<String, String> body = new LinkedHashMap<>();
      body.put( "code", "bad-path" );
      body.put( "message", "This address can't be used" );
      write( resp, HttpServletResponse.SC_BAD_REQUEST, body );
      return;
    }
    String path = normalised.get();

    Missing m;
    try {
      m = missing( path, states.get() );
    } catch ( RuntimeException e ) {
      m = null; // can't tell: let the request through, as before
    }
    if ( m == null && path.equalsIgnoreCase( "/xmla" ) && !queryEngine.getAsBoolean() ) {
      m = new Missing( Engine.ANALYSIS, false ); // Mondrian itself isn't there
    }
    if ( m != null ) {
      Map<String, String> body = new LinkedHashMap<>();
      body.put( "code", NOT_INSTALLED );
      body.put( "engine", m.engine.id() );
      body.put( "part", m.designer ? "designer" : "runtime" );
      body.put( "message", message( m ) );
      write( resp, HttpServletResponse.SC_NOT_FOUND, body );
      return;
    }

    // the guards of the loaded plugins: a check that can't run refuses, it never lets a guarded request through
    Optional<PluginAccess.Denied> denied;
    Optional<PluginAccess.Closed> closed;
    PluginAccess a;
    try {
      a = access.get();
      Predicate<String> user = holds.get();
      closed = a.unavailable( path, req.getMethod(), req::getParameter, user );
      denied = closed.isPresent() ? Optional.empty() : a.check( path, req.getMethod(), req::getParameter, user );
    } catch ( RuntimeException e ) {
      log.error( "Plugin permissions: {} {} can't be checked, so it is refused", req.getMethod(), path, e );
      Map<String, String> body = new LinkedHashMap<>();
      body.put( "code", PERMISSION_REQUIRED );
      body.put( "message", "This can't be checked now" );
      write( resp, HttpServletResponse.SC_FORBIDDEN, body );
      return;
    }
    if ( closed.isPresent() ) {
      // CWBA-1116, fail closed: the content of a file whose plugin is out is refused to everyone
      PluginAccess.Closed c = closed.get();
      Map<String, String> body = new LinkedHashMap<>();
      if ( c.engineMissing() ) {
        body.put( "code", NOT_INSTALLED );
        body.put( "engine", c.plugin() );
        body.put( "part", "runtime" );
        body.put( "message", "This needs the " + c.name() + " plugin" );
      } else {
        body.put( "code", PLUGIN_UNAVAILABLE );
        body.put( "plugin", c.plugin() );
        body.put( "message", "This needs the " + c.name() + " plugin, which is turned off or didn't load" );
      }
      write( resp, HttpServletResponse.SC_NOT_FOUND, body );
      return;
    }
    if ( denied.isPresent() ) {
      PluginAccess.Denied d = denied.get();
      String label = a.rules().label( d.permission(), req.getLocale() );
      Map<String, String> body = new LinkedHashMap<>();
      body.put( "code", PERMISSION_REQUIRED );
      body.put( "plugin", d.plugin() );
      body.put( "permission", d.permission() );
      body.put( "label", label );
      body.put( "message", "You need the " + label + " permission" );
      write( resp, HttpServletResponse.SC_FORBIDDEN, body );
      return;
    }
    chain.doFilter( request, response );
  }

  private static void write( HttpServletResponse resp, int status, Map<String, String> body ) throws IOException {
    resp.setStatus( status );
    resp.setContentType( "application/json" );
    resp.setCharacterEncoding( StandardCharsets.UTF_8.name() );
    resp.setHeader( "Cache-Control", "no-store" );
    resp.getWriter().write( JSON.writeValueAsString( body ) );
  }

  private static boolean isSignedIn() {
    Authentication who = SecurityContextHolder.getContext().getAuthentication();
    return who != null && who.isAuthenticated() && !( who instanceof AnonymousAuthenticationToken );
  }

  @Override
  public void destroy() {
    // nothing to release
  }
}
