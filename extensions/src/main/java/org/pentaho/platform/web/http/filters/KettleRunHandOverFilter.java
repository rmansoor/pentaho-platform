/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.filters;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.pentaho.platform.plugin.services.pipelines.SpoonRuns;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * While pipelines run on workers, answers the calls to the server's own Carte (/kettle/*) that would run something
 * inside this server: see {@link SpoonRuns}. Mapped to the Carte servlet after {@link KettleAccessFilter}, which still
 * decides who may call Carte at all.
 */
public class KettleRunHandOverFilter implements Filter {

  /** Spoon posts a transformation's or job's XML; more than this isn't read. */
  static final int LONGEST_BODY = 20 * 1024 * 1024;

  private final SpoonRuns runs;

  public KettleRunHandOverFilter() {
    this( SpoonRuns.get() );
  }

  KettleRunHandOverFilter( SpoonRuns runs ) {
    this.runs = runs;
  }

  @Override
  public void init( FilterConfig config ) {
    // nothing to set up
  }

  @Override
  public void destroy() {
    // nothing to release
  }

  @Override
  public void doFilter( ServletRequest request, ServletResponse response, FilterChain chain )
    throws IOException, ServletException {
    HttpServletRequest req = (HttpServletRequest) request;
    HttpServletResponse resp = (HttpServletResponse) response;
    if ( !runs.handsOver() ) {
      // runs stay in the server: Carte answers, and a run it starts is logged and audited (CWDI-327)
      runs.recordServerRun( req.getPathInfo(), () -> parameters( req ) );
      chain.doFilter( request, response );
      return;
    }
    Map<String, String> query = parameters( req );
    Optional<SpoonRuns.Answer> answer;
    try {
      answer = runs.answer( req.getPathInfo(), query, () -> body( req ) );
    } catch ( UncheckedIOException e ) {
      resp.sendError( HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE );
      return;
    }
    if ( answer.isEmpty() ) {
      chain.doFilter( request, response );
      return;
    }
    resp.setStatus( answer.get().status() );
    resp.setContentType( answer.get().contentType() );
    resp.setHeader( "X-Content-Type-Options", "nosniff" );
    resp.setHeader( "Cache-Control", "no-store" );
    byte[] bytes = answer.get().body().getBytes( StandardCharsets.UTF_8 );
    resp.setContentLength( bytes.length );
    resp.getOutputStream().write( bytes );
  }

  /** The request's parameters, the first value of each. */
  private static Map<String, String> parameters( HttpServletRequest req ) {
    Map<String, String> query = new HashMap<>();
    req.getParameterMap().forEach( ( name, values ) -> {
      if ( values != null && values.length > 0 ) {
        query.put( name, values[ 0 ] );
      }
    } );
    return query;
  }

  private static String body( HttpServletRequest req ) {
    try ( Reader reader = req.getReader() ) {
      StringBuilder text = new StringBuilder();
      char[] buffer = new char[ 8192 ];
      int n;
      while ( ( n = reader.read( buffer ) ) > 0 ) {
        text.append( buffer, 0, n );
        if ( text.length() > LONGEST_BODY ) {
          throw new UncheckedIOException( new IOException( "too long" ) );
        }
      }
      return text.toString();
    } catch ( IOException e ) {
      throw new UncheckedIOException( e );
    }
  }
}
