/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU Lesser General Public License, version 2.1 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU Lesser General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/old-licenses/lgpl-2.1.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU Lesser General Public License for more details.
 *
 *
 * Copyright (c) 2002-2023 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.web.servlet;

import com.google.common.annotations.VisibleForTesting;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.glassfish.jersey.jettison.JettisonFeature;
import org.glassfish.jersey.media.multipart.MultiPartFeature;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.server.ServerProperties;
import org.glassfish.jersey.servlet.ServletContainer;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.objfac.spring.SpringScopeSessionHolder;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * This should only be used by a plugin in the plugin.spring.xml file to initialize a Jersey. The presence of this
 * servlet in the spring file will make it possible to write JAX-RS POJOs in your plugin. The resources and providers
 * are the beans of the plugin's Spring application context.
 *
 * @author Aaron Phillips
 */
public class JAXRSPluginServlet extends ServletContainer implements ApplicationContextAware {

  private static final long serialVersionUID = 457538570048660945L;
  private static final String APPLICATION_WADL = "application.wadl";

  static final int UNDER_KNOWN_ERROR_RANGE = 399;
  static final int OVER_KNOWN_ERROR_RANGE = 600;

  // Matches: application.wadl, application.wadl/xsd0.xsd
  // Does not match: application.wadl/.xsd, application.wadl/xsd0/xsd0.xsd, application.wadl/a.xml
  private static final Pattern WADL_PATTERN = Pattern.compile( "(.*)" + APPLICATION_WADL + "(/[A-Za-z0-9_]+(.xsd)+)*" );

  private ApplicationContext applicationContext;

  private final ResourceConfig jerseyConfig;
  private boolean configured;

  public static final ThreadLocal requestThread = new ThreadLocal();

  private static final Log logger = LogFactory.getLog( JAXRSPluginServlet.class );

  public JAXRSPluginServlet() {
    this( new ResourceConfig() );
  }

  private JAXRSPluginServlet( ResourceConfig jerseyConfig ) {
    super( jerseyConfig );
    this.jerseyConfig = jerseyConfig;
  }

  public void setApplicationContext( ApplicationContext applicationContext ) throws BeansException {
    this.applicationContext = applicationContext;
  }

  protected ConfigurableApplicationContext getContext() {
    return (ConfigurableApplicationContext) applicationContext;
  }

  @Override
  public void service( HttpServletRequest request, HttpServletResponse response ) throws ServletException, IOException {
    logger.debug( "servicing request for resource " + request.getPathInfo() ); //$NON-NLS-1$

    // Jersey's Servlet only responds to 'application.wadl', Plugin requests always have 'plugin/PLUGIN_NAME/api' as a
    // predicate i.e. /plugin/data-access/api/application.wadl.
    //
    // If the request ends with application.wadl, dispatch a wrapped request that rewrites the url to plain
    // 'application.wadl'. These requests should be seldom and don't need to be that performant.
    boolean wadlRequest = request.getPathInfo() != null && WADL_PATTERN.matcher( request.getPathInfo() ).find();
    if ( wadlRequest ) {
      final HttpServletRequest originalRequest = request;
      request = new WadlRequest( originalRequest );
      if ( originalRequest.getRequestURL() != null ) {
        requestThread.set( originalRequest.getRequestURL().toString() );
      } else if ( originalRequest.getRequestURI() != null ) {
        requestThread.set( originalRequest.getRequestURI().toString() );
      }
    }

    // Ensure that Resource beans (and others these consume) can use Spring scope="session".
    // See StandaloneSpringPentahoObjectFactory. There's likely a better way to solve this issue.
    // Perhaps in HttpSessionPentahoSessionIntegrationFilter, or even PentahoSessionHolder,
    // but this is the place which is solving the current need, and with a lesser impact.
    IPentahoSession previousSpringSession = SpringScopeSessionHolder.SESSION.get();
    SpringScopeSessionHolder.SESSION.set( PentahoSessionHolder.getSession() );
    try {
      callParentServiceMethod( request, response );
    } finally {
      SpringScopeSessionHolder.SESSION.set( previousSpringSession );
      if ( wadlRequest ) {
        requestThread.remove();
      }
    }

    // JAX-RS Response return objects do not trigger the "error state" in the HttpServletResponse
    // Forcing all HTTP Error Status into "sendError" enables the configuration of custom error
    // pages in web.xml.
    if ( !response.isCommitted() && response.getStatus() > UNDER_KNOWN_ERROR_RANGE && response.getStatus() < OVER_KNOWN_ERROR_RANGE ) {
      response.sendError( response.getStatus() );
    }
  }

  // wrapped in its own method for easier stubbing
  @VisibleForTesting
  protected void callParentServiceMethod( HttpServletRequest request, HttpServletResponse response )
    throws ServletException, IOException {
    super.service( request, response );
  }

  @Override
  public void init() throws ServletException {
    if ( !configured ) {
      configure( jerseyConfig );
      configured = true;
    }
    super.init();
  }

  /**
   * Fills the Jersey configuration: the beans of the plugin's Spring context, the WADL generator config and the
   * logging. Subclasses may override this to add more, and should call super.
   */
  protected void configure( ResourceConfig config ) {
    config.property( ServerProperties.WADL_GENERATOR_CONFIG, PentahoWadlGeneratorConfig.class.getName() );
    // JSON for JAXB beans in the mapped notation of 10.1, written by JAXBContextResolver through Jettison
    config.register( JettisonFeature.class );
    // multipart/form-data parts (@FormDataParam) of the import, publish and restore endpoints
    config.register( MultiPartFeature.class );
    if ( logger.isDebugEnabled() ) {
      config.property( ServerProperties.TRACING, "ALL" );
      config.property( ServerProperties.TRACING_THRESHOLD, "VERBOSE" );
    }
    SpringBeanRegistry.register( config, getContext() );
  }

  /** Presents a request for application.wadl (or one of its schemas) as a request relative to this servlet. */
  static class WadlRequest extends HttpServletRequestWrapper {
    private final HttpServletRequest original;
    private final String appWadlUrl;

    WadlRequest( HttpServletRequest original ) {
      super( original );
      this.original = original;
      this.appWadlUrl = original.getPathInfo().substring( original.getPathInfo().indexOf( APPLICATION_WADL ) );
    }

    @Override public String getPathInfo() {
      return appWadlUrl;
    }

    @Override public StringBuffer getRequestURL() {
      String url = original.getRequestURL().toString();
      return new StringBuffer( url.substring( 0, url.indexOf( original.getPathInfo() ) ) + "/" + appWadlUrl );
    }

    @Override public String getRequestURI() {
      String uri = original.getRequestURI();
      return uri.substring( 0, uri.indexOf( original.getPathInfo() ) ) + "/" + appWadlUrl;
    }
  }
}
