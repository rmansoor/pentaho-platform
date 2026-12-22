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
import jakarta.servlet.http.HttpServletRequest;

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

  /** A Tray worker's addresses in Studio Pipelines: it proves itself with a signed claim or its run's token. */
  static final java.util.regex.Pattern SESSIONLESS = java.util.regex.Pattern.compile(
    "/plugin/studio-pipelines/api/v1/worker/runs/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/(claim|renew)" );

  public PentahoAwareCharacterEncodingFilter() {
    super();
  }

  // ~ Methods ===============================================================

  @Override
  protected String selectEncoding( final ServletRequest request ) {
    if ( request instanceof HttpServletRequest ) {
      HttpServletRequest httpRequest = (HttpServletRequest) request;
      // Requests that are answered without a sign-in and without a session (SESSIONLESS) get no session here either.
      String enc = ( SESSIONLESS.matcher( String.valueOf( httpRequest.getServletPath() ) + String.valueOf( httpRequest.getPathInfo() ) ).matches()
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
