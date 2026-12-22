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
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import org.pentaho.database.IDatabaseDialect;
import org.pentaho.database.model.IDatabaseConnection;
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

  /**
   * The settings marked secret in the connector's descriptor (CWBA-620). {@code password} is the connection's password
   * field; the others are attributes of the connection. Stored encrypted ({@link ConnectorSecrets}), never returned.
   */
  Set<String> secretProperties();

  /**
   * The connection's non-secret settings as the connector sees them, defaults filled in: where and as whom it connects.
   * Two connections with equal settings go to the same place, so a saved secret may be kept for them.
   */
  Map<String, String> settings( IDatabaseConnection connection );

  /**
   * What the driver gets besides the URL: the user, the password and the settings that aren't in the URL, with the
   * secrets decrypted. Never log it.
   */
  Properties connectionProperties( IDatabaseConnection connection );
}
