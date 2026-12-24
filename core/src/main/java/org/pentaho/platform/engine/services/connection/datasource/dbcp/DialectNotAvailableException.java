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


package org.pentaho.platform.engine.services.connection.datasource.dbcp;

import org.pentaho.platform.api.data.DBDatasourceServiceException;

/**
 * A connection's type has no dialect on this server, usually because its JDBC driver isn't installed: the dialect
 * service only offers dialects whose driver it can load. For example a connection kept from an older server, for a
 * database this server doesn't come with. The start-up listeners log it as one warning, not an error.
 */
public class DialectNotAvailableException extends DBDatasourceServiceException {

  private static final long serialVersionUID = 1L;

  public DialectNotAvailableException( String message ) {
    super( message );
  }
}
