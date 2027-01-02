/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines.runtime;

import com.crosswalkdata.platform.pipelines.PipelinesRuntime;
import com.fasterxml.jackson.core.JsonProcessingException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.Response;
import org.pentaho.di.core.bowl.Bowl;
import org.pentaho.di.repository.Repository;
import org.pentaho.di.www.CarteServlet;
import org.pentaho.metastore.api.IMetaStore;
import org.pentaho.platform.plugin.services.exporter.MetaStoreExportUtil;
import org.pentaho.platform.web.http.api.resources.PdiJobEntriesResource;
import org.pentaho.platform.web.http.filters.KettleRunHandOverFilter;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * The Pipelines runtime plugin's side of {@link PipelinesRuntime} (CWBA-885), published to {@code PentahoSystem} by
 * the plugin's {@code plugin.spring.xml}. Calls come from core, on the web application's class loader; each one runs
 * with this plugin's class loader as the thread's context loader, because Kettle looks classes and resources up there.
 */
public class ServerPipelinesRuntime implements PipelinesRuntime {

  private final KettleRunHandOverFilter handOver = new KettleRunHandOverFilter();
  private volatile HttpServlet carte;

  @Override
  public int releaseFinished( Object job, Object trans ) {
    return inPlugin( () -> PdiJobEntriesResource.releaseFinished( job, trans ) );
  }

  @Override
  public Bowl repositoryBowl( Object repository ) {
    return repository instanceof Repository r ? r.getBowl() : null;
  }

  @Override
  public IMetaStore repositoryMetaStore() throws Exception {
    ClassLoader before = Thread.currentThread().getContextClassLoader();
    Thread.currentThread().setContextClassLoader( getClass().getClassLoader() );
    try {
      return MetaStoreExportUtil.connectToRepository( null ).getRepositoryMetaStore();
    } finally {
      Thread.currentThread().setContextClassLoader( before );
    }
  }

  /**
   * The hand-over to the run service first (CWDI-326, the Kettle Run Hand-over Filter that was in {@code web.xml}),
   * then Carte itself.
   */
  @Override
  public void carte( HttpServletRequest request, HttpServletResponse response, ServletConfig config )
    throws IOException, ServletException {
    ClassLoader before = Thread.currentThread().getContextClassLoader();
    Thread.currentThread().setContextClassLoader( getClass().getClassLoader() );
    try {
      HttpServlet servlet = carteServlet( config );
      FilterChain toCarte = ( req, resp ) -> servlet.service( req, resp );
      handOver.doFilter( request, response, toCarte );
    } finally {
      Thread.currentThread().setContextClassLoader( before );
    }
  }

  private HttpServlet carteServlet( ServletConfig config ) throws ServletException {
    HttpServlet servlet = carte;
    if ( servlet == null ) {
      synchronized ( this ) {
        servlet = carte;
        if ( servlet == null ) {
          servlet = new CarteServlet();
          servlet.init( config );
          carte = servlet;
        }
      }
    }
    return servlet;
  }

  @Override
  public Response runStates() {
    return answer( () -> new PdiJobEntriesResource().getStates() );
  }

  @Override
  public Response controlRun( String kind, String id, String action, String requestedWith ) {
    return answer( () -> new PdiJobEntriesResource().control( kind, id, action, requestedWith ) );
  }

  @Override
  public Response jobDetails( String id ) {
    return answer( () -> new PdiJobEntriesResource().getDetails( id ) );
  }

  /** Stops Carte's servlet with the plugin. */
  public void destroy() {
    HttpServlet servlet = carte;
    carte = null;
    if ( servlet != null ) {
      servlet.destroy();
    }
  }

  @FunctionalInterface
  interface Call<T> {
    T call() throws JsonProcessingException;
  }

  private <T> T inPlugin( java.util.function.Supplier<T> call ) {
    ClassLoader before = Thread.currentThread().getContextClassLoader();
    Thread.currentThread().setContextClassLoader( getClass().getClassLoader() );
    try {
      return call.get();
    } finally {
      Thread.currentThread().setContextClassLoader( before );
    }
  }

  private Response answer( Call<Response> call ) {
    return inPlugin( () -> {
      try {
        return call.call();
      } catch ( JsonProcessingException e ) {
        throw new UncheckedIOException( e );
      }
    } );
  }
}
