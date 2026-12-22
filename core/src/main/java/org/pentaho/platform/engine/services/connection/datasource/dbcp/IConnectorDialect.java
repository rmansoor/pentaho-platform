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

import java.sql.Driver;
import org.pentaho.database.IDatabaseDialect;
import org.pentaho.database.IDriverLocator;

/**
 * The dialect of a connection type that a connector plugin provides (CWBA-619). Its driver lives in the connector's
 * own class loader, never in WEB-INF/lib or tomcat/lib, so pools and data sources take it from here instead of
 * {@code Class.forName} and {@link java.sql.DriverManager}.
 */
public interface IConnectorDialect extends IDatabaseDialect, IDriverLocator {

  /** The connector's id. */
  String connectorId();

  /** The connector's driver: it accepts only the connector's own URLs. */
  Driver connectorDriver();
}
