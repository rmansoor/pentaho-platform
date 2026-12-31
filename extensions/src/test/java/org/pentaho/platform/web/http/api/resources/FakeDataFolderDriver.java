/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Properties;
import java.util.logging.Logger;
import org.pentaho.helix.connector.spi.DataFolder;
import org.pentaho.helix.connector.spi.DataFolders;

/**
 * For ConnectorDataFoldersTest: packed into a connector jar at test time. Its folder is the one chosen in
 * Administration, else -Dfake.root's value when given as a system property named in {@link #ROOT}, else a default.
 */
public final class FakeDataFolderDriver implements Driver, DataFolder {

  public static final String ROOT = "fake.data.root";

  @Override
  public InUse dataFolder() throws SQLException {
    String p = System.getProperty( ROOT );
    if ( p != null ) {
      return new InUse( Path.of( p ), Source.PROPERTY, ROOT, "FAKE_ROOT" );
    }
    return DataFolders.chosen( "fake" ).map( f -> new InUse( f, Source.ADMINISTRATION, ROOT, "FAKE_ROOT" ) )
      .orElse( new InUse( Path.of( "/default/fake" ), Source.DEFAULT, ROOT, "FAKE_ROOT" ) );
  }

  @Override
  public Connection connect( String url, Properties info ) {
    return null;
  }

  @Override
  public boolean acceptsURL( String url ) {
    return url != null && url.startsWith( "jdbc:fake:" );
  }

  @Override
  public DriverPropertyInfo[] getPropertyInfo( String url, Properties info ) {
    return new DriverPropertyInfo[ 0 ];
  }

  @Override
  public int getMajorVersion() {
    return 1;
  }

  @Override
  public int getMinorVersion() {
    return 0;
  }

  @Override
  public boolean jdbcCompliant() {
    return false;
  }

  @Override
  public Logger getParentLogger() throws SQLFeatureNotSupportedException {
    throw new SQLFeatureNotSupportedException();
  }
}
