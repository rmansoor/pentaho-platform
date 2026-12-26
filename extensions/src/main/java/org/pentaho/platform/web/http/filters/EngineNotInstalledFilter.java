/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.filters;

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
import org.pentaho.platform.engine.core.system.Engines.Engine;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * A missing engine answers clearly (engine-plugins design, rule 8; CWBA-1032): a request for a Reporting, Pipelines or
 * Analysis address on a server without that engine gets 404 with
 * {@code {"code":"engine-not-installed","engine":"reporting","part":"runtime","message":"This needs the Reporting plugin"}},
 * never a stack trace or an empty 500. The console turns the code into its own message.
 * <p>
 * Only for a signed-in user: a request without a sign-in passes on unchanged, to be refused or served as before, so
 * nobody learns which engines a server has without signing in. The addresses:
 * <ul>
 *   <li>{@code /plugin/<id>/…} of an engine's runtime or designer plugin that isn't loaded;</li>
 *   <li>{@code /api/repos/<file>/…} of a file the engine runs (run, view, parameters, report jobs);</li>
 *   <li>Pipelines only: {@code /api/pipeline-runs/…} and the server's Carte at {@code /kettle/…}.</li>
 * </ul>
 */
public class EngineNotInstalledFilter implements Filter {

  public static final String CODE = "engine-not-installed";
  private static final ObjectMapper JSON = new ObjectMapper();

  private final Supplier<List<Engines.State>> states;

  public EngineNotInstalledFilter() {
    this( Engines::states );
  }

  EngineNotInstalledFilter( Supplier<List<Engines.State>> states ) {
    this.states = states;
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

  /** What the request at this path (normalised, as ScheduleOutputFolderFilter does) needs and lacks; null for nothing. */
  static Missing missing( String path, List<Engines.State> states ) {
    for ( Engines.State state : states ) {
      Engine e = state.engine();
      if ( !state.runtime() ) {
        for ( String plugin : e.runtimePlugins() ) {
          if ( under( path, "/plugin/" + plugin ) ) {
            return new Missing( e, false );
          }
        }
        for ( String plugin : e.designerPlugins() ) {
          if ( under( path, "/plugin/" + plugin ) ) {
            return new Missing( e, false );
          }
        }
        if ( e == Engine.PIPELINES && ( under( path, "/api/pipeline-runs" ) || under( path, "/kettle" ) ) ) {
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
          if ( !e.runtimePlugins().contains( plugin ) && under( path, "/plugin/" + plugin ) ) {
            return new Missing( e, true );
          }
        }
      }
    }
    return null;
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
    String uri = req.getRequestURI();
    String context = req.getContextPath() == null ? "" : req.getContextPath();
    String path = ScheduleOutputFolderFilter.normalise(
      uri != null && uri.startsWith( context ) ? uri.substring( context.length() ) : String.valueOf( uri ) );
    Missing m;
    try {
      m = missing( path, states.get() );
    } catch ( RuntimeException e ) {
      m = null; // can't tell: let the request through, as before
    }
    if ( m == null ) {
      chain.doFilter( request, response );
      return;
    }
    Map<String, String> body = new LinkedHashMap<>();
    body.put( "code", CODE );
    body.put( "engine", m.engine.id() );
    body.put( "part", m.designer ? "designer" : "runtime" );
    body.put( "message", message( m ) );
    HttpServletResponse resp = (HttpServletResponse) response;
    resp.setStatus( HttpServletResponse.SC_NOT_FOUND );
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
