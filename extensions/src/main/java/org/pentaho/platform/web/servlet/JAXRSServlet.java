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
 * Copyright (c) 2002-2021 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.web.servlet;

import com.google.common.annotations.VisibleForTesting;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.glassfish.jersey.jettison.JettisonFeature;
import org.glassfish.jersey.media.multipart.MultiPartFeature;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.server.ServerProperties;
import org.glassfish.jersey.servlet.ServletContainer;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.objfac.spring.PentahoBeanScopeValidatorPostProcessor;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.context.ConfigurableWebApplicationContext;
import org.springframework.web.context.support.XmlWebApplicationContext;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

/**
 * The server-wide JAX-RS servlet (mapped to /api/*). Its resources and providers are the beans of
 * system/pentahoServices.spring.xml, created and wired by Spring and served by Jersey.
 * <p>
 * Jersey 3 init parameters (set them on the servlet in web.xml): {@value ServerProperties#WADL_GENERATOR_CONFIG}
 * names the WADL generator config class, see {@link PentahoWadlGeneratorConfig}.
 *
 * @author Aaron Phillips
 */
public class JAXRSServlet extends ServletContainer {

  private static final long serialVersionUID = 457538570048660945L;

  private static final Log logger = LogFactory.getLog( JAXRSServlet.class );
  public static final String MIME_TYPE = "mime-type";
  public static final String GET_HEADERS = "getHeaders";
  public static final String SET_STATUS = "setStatus";
  public static final String ACCEPT = "accept";
  public static final String GET = "GET";
  protected boolean SendEmptyEntityForServicesFlag;

  private final ResourceConfig jerseyConfig;
  private boolean configured;

  /** The response of the request being serviced on this thread, for the exception mappers. */
  private final transient ThreadLocal<HttpServletResponse> currentResponse = new ThreadLocal<>();

  public JAXRSServlet() {
    this( new ResourceConfig() );
  }

  private JAXRSServlet( ResourceConfig jerseyConfig ) {
    super( jerseyConfig );
    this.jerseyConfig = jerseyConfig;
  }

  protected ConfigurableApplicationContext getContext() {
    return (ConfigurableApplicationContext) getAppContext();
  }

  @Override
  public void service( HttpServletRequest request, HttpServletResponse response ) throws ServletException, IOException {

    if ( logger.isDebugEnabled() ) {
      logger.debug( "servicing request for resource " + request.getPathInfo() ); //$NON-NLS-1$
    }

    if ( request.getMethod().equals( GET ) ) {
      // Extension to allow accept type override from mime-type query param
      final String mimeType = request.getParameter( MIME_TYPE );
      if ( mimeType != null ) {
        request = new AcceptOverrideRequest( request, mimeType );
      }
    }

    final HttpServletResponse wrapped = new ErrorStatusResponse( response, !SendEmptyEntityForServicesFlag );
    currentResponse.set( wrapped );
    try {
      callParentServiceMethod( request, wrapped );
    } finally {
      currentResponse.remove();
    }
  }

  // wrapped in its own method for easier stubbing
  @VisibleForTesting
  protected void callParentServiceMethod( HttpServletRequest request, HttpServletResponse response )
    throws ServletException, IOException {
    super.service( request, response );
  }

  @VisibleForTesting
  protected ApplicationContext getAppContext() {

    ConfigurableWebApplicationContext wac = new XmlWebApplicationContext() {
      @Override
      protected Resource getResourceByPath( String path ) {
        return new FileSystemResource( new File( path ) );
      }
    };

    wac.setServletContext( getServletContext() );
    wac.setServletConfig( getServletConfig() );
    wac.setNamespace( getServletName() );
    String springFile =
      PentahoSystem.getApplicationContext()
        .getSolutionPath( "system" + File.separator + "pentahoServices.spring.xml" ); //$NON-NLS-1$ //$NON-NLS-2$
    wac.setConfigLocations( new String[] { springFile } );
    wac.addBeanFactoryPostProcessor( new PentahoBeanScopeValidatorPostProcessor() );
    wac.refresh();

    return wac;
  }

  @Override public void init() throws ServletException {
    SendEmptyEntityForServicesFlag =
      Boolean.parseBoolean( PentahoSystem.getSystemSetting( "pentaho.xml", "set-empty-entity-rest-services", "true" ) );
    if ( !configured ) {
      configure( jerseyConfig );
      configured = true;
    }
    super.init();
  }

  /**
   * Fills the Jersey configuration: the Spring beans, the error handling and the logging. Subclasses may override
   * this to add more, and should call super.
   */
  protected void configure( ResourceConfig config ) {
    // The status is always written with setStatus, so ErrorStatusResponse decides between setStatus and sendError
    config.property( ServerProperties.RESPONSE_SET_STATUS_OVER_SEND_ERROR, true );
    config.register( new WebApplicationExceptionMapper() );
    // JSON for JAXB beans in the mapped notation of 10.1, written by JAXBContextResolver through Jettison
    config.register( JettisonFeature.class );
    // multipart/form-data parts (@FormDataParam) of the import, publish and restore endpoints
    config.register( MultiPartFeature.class );
    config.register( new AccessDeniedExceptionMapper() );
    config.register( new AuthenticationExceptionMapper() );
    if ( logger.isDebugEnabled() ) {
      config.property( ServerProperties.TRACING, "ALL" );
      config.property( ServerProperties.TRACING_THRESHOLD, "VERBOSE" );
    }
    SpringBeanRegistry.register( config, getContext() );
  }

  private void sendError( int status, String message ) {
    HttpServletResponse response = currentResponse.get();
    try {
      if ( message == null ) {
        response.sendError( status );
      } else {
        response.sendError( status, message );
      }
    } catch ( IOException e ) {
      logger.warn( "Could not send error " + status, e );
    }
  }

  /** A WebApplicationException becomes sendError( status, entity.toString() ), or no message without an entity. */
  class WebApplicationExceptionMapper implements ExceptionMapper<WebApplicationException> {
    @Override public Response toResponse( WebApplicationException ex ) {
      final Response exResponse = ex.getResponse();
      final String entity = exResponse.getEntity() != null ? exResponse.getEntity().toString() : null;
      sendError( exResponse.getStatus(), entity );
      return Response.status( exResponse.getStatus() ).build();
    }
  }

  class AccessDeniedExceptionMapper implements ExceptionMapper<AccessDeniedException> {
    @Override public Response toResponse( AccessDeniedException ex ) {
      sendError( Response.Status.FORBIDDEN.getStatusCode(), null );
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
  }

  class AuthenticationExceptionMapper implements ExceptionMapper<AuthenticationException> {
    @Override public Response toResponse( AuthenticationException ex ) {
      sendError( Response.Status.FORBIDDEN.getStatusCode(), null );
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
  }

  /** Handles a mime-type query parameter as if it were the Accept header. */
  static class AcceptOverrideRequest extends HttpServletRequestWrapper {
    private final String mimeType;

    AcceptOverrideRequest( HttpServletRequest request, String mimeType ) {
      super( request );
      this.mimeType = mimeType;
    }

    @Override public String getHeader( String name ) {
      return ACCEPT.equalsIgnoreCase( name ) ? mimeType : super.getHeader( name );
    }

    @Override public Enumeration<String> getHeaders( String name ) {
      return ACCEPT.equalsIgnoreCase( name ) ? Collections.enumeration( Collections.singletonList( mimeType ) )
        : super.getHeaders( name );
    }

    @Override public Enumeration<String> getHeaderNames() {
      List<String> names = new ArrayList<>();
      boolean hasAccept = false;
      for ( Enumeration<String> e = super.getHeaderNames(); e != null && e.hasMoreElements(); ) {
        String name = e.nextElement();
        hasAccept |= ACCEPT.equalsIgnoreCase( name );
        names.add( name );
      }
      if ( !hasAccept ) {
        names.add( HttpHeaders.ACCEPT );
      }
      return Collections.enumeration( names );
    }
  }

  /**
   * Applies the empty-entity setting. When it is off, a 4xx or 5xx status is sent with sendError so the container's
   * error page is used. Once an error was sent, later status changes are ignored.
   */
  static class ErrorStatusResponse extends HttpServletResponseWrapper {
    private final boolean useSendError;
    private boolean errorSent;

    ErrorStatusResponse( HttpServletResponse response, boolean useSendError ) {
      super( response );
      this.useSendError = useSendError;
    }

    @Override public void setStatus( int sc ) {
      if ( errorSent ) {
        return;
      }
      if ( useSendError && sc >= 400 && sc < 600 ) {
        try {
          Response.Status status = Response.Status.fromStatusCode( sc );
          String reasonPhrase = status == null ? null : status.getReasonPhrase();
          if ( reasonPhrase == null || reasonPhrase.isEmpty() ) {
            sendError( sc );
          } else {
            sendError( sc, reasonPhrase );
          }
        } catch ( IOException e ) {
          throw new IllegalStateException( e );
        }
      } else {
        super.setStatus( sc );
      }
    }

    @Override public void sendError( int sc ) throws IOException {
      if ( !errorSent ) {
        errorSent = true;
        super.sendError( sc );
      }
    }

    @Override public void sendError( int sc, String msg ) throws IOException {
      if ( !errorSent ) {
        errorSent = true;
        super.sendError( sc, msg );
      }
    }
  }
}
