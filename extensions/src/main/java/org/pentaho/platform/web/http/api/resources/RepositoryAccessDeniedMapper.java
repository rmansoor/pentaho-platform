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

package org.pentaho.platform.web.http.api.resources;

import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;

/**
 * The repository refusing the caller, wherever a REST method of the platform's API lets it through (CWBA-826): a 403
 * with one plain sentence, not a server error page. The sentence names no path, role or permission; the repository's
 * own message, which can, is logged at debug level only.
 */
@Provider
public class RepositoryAccessDeniedMapper implements ExceptionMapper<UnifiedRepositoryAccessDeniedException> {

  /** What a refused caller reads. */
  public static final String MESSAGE = "You don't have permission to do this. Ask an administrator if you need it.";

  private static final Log logger = LogFactory.getLog( RepositoryAccessDeniedMapper.class );

  @Override
  public Response toResponse( UnifiedRepositoryAccessDeniedException e ) {
    if ( logger.isDebugEnabled() ) {
      logger.debug( "Repository request refused", e );
    }
    return Response.status( Response.Status.FORBIDDEN ).entity( MESSAGE ).type( MediaType.TEXT_PLAIN ).build();
  }
}
