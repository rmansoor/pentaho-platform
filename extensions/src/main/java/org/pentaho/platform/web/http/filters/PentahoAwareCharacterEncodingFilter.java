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



package org.pentaho.platform.web.http.filters;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.web.http.messages.Messages;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.http.HttpServletMapping;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.MappingMatch;

import java.net.MalformedURLException;

/**
 * Looks at the <code>context-param</code> named <code>encoding</code> in <code>web.xml</code> for its encoding
 * selection. If not found, falls back to method used by superclass. Finally, defaults to <code>UTF-8</code>.
 * 
 * @author mlowery
 */
public class PentahoAwareCharacterEncodingFilter extends SetCharacterEncodingFilter {

  // ~ Static fields/initializers ============================================

  private static final Log logger = LogFactory.getLog( PentahoAwareCharacterEncodingFilter.class );

  public static final String INIT_PARAM_ENCODING = "encoding"; //$NON-NLS-1$

  public static final String DEFAULT_CHAR_ENCODING = "UTF-8"; //$NON-NLS-1$

  // ~ Instance fields =======================================================

  // ~ Constructors ==========================================================

  /**
   * A Tray worker's addresses in Studio Pipelines: it proves itself with a signed claim or its run's token. And the run
   * grant addresses (CWBA-624d): a worker proves itself with its run's grant and signature. And Studio Dashboards
   * embedded in another site (CWBA-715): the page proves itself with a signed embed token; exact addresses only.
   */
  static final java.util.regex.Pattern SESSIONLESS = java.util.regex.Pattern.compile(
    "/plugin/studio-pipelines/api/v1/worker/runs/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/(claim|renew)"
      + "|/api/grants/v1/(bind|renew|connections/resolve|connections/native|drivers|drivers/content)"
      + "|/api/grants/v1/vfs/(list|stat|exists|probe|mkdir|delete|read|write)"
      + "|/plugin/studio-dashboards/api/embed/(view|app\\.js|app\\.css|session|refresh|dashboard|data|members|file)" );

  public PentahoAwareCharacterEncodingFilter() {
    super();
  }

  // ~ Methods ===============================================================

  /**
   * CWBA-521: a GET or HEAD for a file of the web app itself (served by the container's default servlet, such as
   * ping/alive.gif or a script or style sheet), from a client that sends no session and no credentials. Nothing on
   * the way to such a file needs a session, so none is made for it. Every other request (the login page, anything
   * that issues a CSRF token, sign-in, single sign-on, plugin content and every request that has a session or
   * credentials) is left as it was. webcontext.js is never one of these: it is written per session.
   */
  static boolean isAnonymousFileRequest( HttpServletRequest request ) {
    String method = request.getMethod();
    if ( !"GET".equals( method ) && !"HEAD".equals( method ) ) {
      return false;
    }
    if ( request.getRequestedSessionId() != null || request.getHeader( "Authorization" ) != null ) {
      return false;
    }
    HttpServletMapping mapping;
    try {
      mapping = request.getHttpServletMapping();
    } catch ( UnsupportedOperationException e ) {
      return false;
    }
    if ( mapping == null || mapping.getMappingMatch() != MappingMatch.DEFAULT ) {
      return false;
    }
    String path = String.valueOf( request.getServletPath() ) + ( request.getPathInfo() == null ? "" : request.getPathInfo() );
    if ( path.isEmpty() || path.endsWith( "/" ) || path.endsWith( PentahoWebContextFilter.WEB_CONTEXT_JS ) || path.contains( ".." ) ) {
      return false;
    }
    try {
      return request.getServletContext().getResource( path ) != null;
    } catch ( MalformedURLException e ) {
      return false;
    }
  }

  @Override
  protected String selectEncoding( final ServletRequest request ) {
    if ( request instanceof HttpServletRequest ) {
      HttpServletRequest httpRequest = (HttpServletRequest) request;
      // Requests that are answered without a sign-in and without a session (SESSIONLESS, and anonymous requests for
      // the web app's own files) get no session here either.
      String enc = ( SESSIONLESS.matcher( String.valueOf( httpRequest.getServletPath() ) + String.valueOf( httpRequest.getPathInfo() ) ).matches()
        || isAnonymousFileRequest( httpRequest )
        ? httpRequest.getServletContext() : httpRequest.getSession( true ).getServletContext() ).getInitParameter(
            PentahoAwareCharacterEncodingFilter.INIT_PARAM_ENCODING );
      if ( StringUtils.isNotBlank( enc ) ) {
        if ( PentahoAwareCharacterEncodingFilter.logger.isDebugEnabled() ) {
          PentahoAwareCharacterEncodingFilter.logger.debug( Messages.getInstance().getString(
            "PentahoAwareCharacterEncodingFilter.ENCODING_IN_CTX", enc ) ); //$NON-NLS-1$
        }
        return enc;
      }
    }
    String enc = super.selectEncoding( request );
    if ( StringUtils.isNotBlank( enc ) ) {
      if ( PentahoAwareCharacterEncodingFilter.logger.isDebugEnabled() ) {
        PentahoAwareCharacterEncodingFilter.logger.debug( Messages.getInstance().getString(
          "PentahoAwareCharacterEncodingFilter.ENCODING_IN_FILTER_INIT", enc ) ); //$NON-NLS-1$
      }
      return enc;
    } else {
      if ( PentahoAwareCharacterEncodingFilter.logger.isWarnEnabled() ) {
        PentahoAwareCharacterEncodingFilter.logger.warn( Messages.getInstance().getString(
            "PentahoAwareCharacterEncodingFilter.COULD_NOT_FIND_ENCODING", //$NON-NLS-1$
            PentahoAwareCharacterEncodingFilter.DEFAULT_CHAR_ENCODING ) );
      }
      return PentahoAwareCharacterEncodingFilter.DEFAULT_CHAR_ENCODING;
    }
  }

}
