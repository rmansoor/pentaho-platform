/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.servlet;

import com.sun.xml.ws.api.ResourceLoader;
import com.sun.xml.ws.api.server.BoundEndpoint;
import com.sun.xml.ws.api.server.Container;
import com.sun.xml.ws.transport.http.servlet.ServletModule;
import jakarta.servlet.ServletContext;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * The Metro container for endpoints published by the platform's servlets. It gives Metro the servlet context, a
 * resource loader on it, and the list of endpoints bound so far, which Metro uses to resolve addresses in WSDL.
 */
class PentahoWebServiceContainer extends Container {

  private final ServletContext servletContext;
  private final List<BoundEndpoint> endpoints = new ArrayList<>();

  private final ServletModule module = new ServletModule() {
    @Override
    public List<BoundEndpoint> getBoundEndpoints() {
      return endpoints;
    }

    @Override
    public String getContextPath() {
      return servletContext.getContextPath();
    }
  };

  private final ResourceLoader resourceLoader = new ResourceLoader() {
    @Override
    public URL getResource( String path ) throws MalformedURLException {
      return servletContext.getResource( "/WEB-INF/" + path );
    }
  };

  PentahoWebServiceContainer( ServletContext servletContext ) {
    this.servletContext = servletContext;
  }

  void addEndpoint( BoundEndpoint endpoint ) {
    endpoints.add( endpoint );
  }

  @Override
  public <T> T getSPI( Class<T> spiType ) {
    if ( spiType.isAssignableFrom( ServletContext.class ) ) {
      return spiType.cast( servletContext );
    }
    if ( spiType.isAssignableFrom( ServletModule.class ) ) {
      return spiType.cast( module );
    }
    if ( spiType.isAssignableFrom( ResourceLoader.class ) ) {
      return spiType.cast( resourceLoader );
    }
    return super.getSPI( spiType );
  }
}
