/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.jcr.backend.oak;

import java.io.PrintWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

/**
 * CWBA-1398: the document store's DataSource as Oak needs it, whatever the pool is set to. Oak's RDB store turns
 * autocommit off and reads with {@code setReadOnly(true)}, then closes the connection without commit or rollback: it
 * leaves ending the transaction to the pool (OAK-2337). Tomcat's JDBC pool (jdbc/jackrabbit in context.xml) does not do
 * that unless {@code rollbackOnReturn} is set, so the next user of the connection got an open read-only transaction,
 * and PostgreSQL refused Oak's {@code setReadOnly(false)} with "Cannot change transaction read-only property in the
 * middle of a transaction". Here a connection is rolled back when Oak closes it with a transaction open. Oak commits
 * its writes itself before closing, so only reads (or a failed write) are rolled back.
 */
final class TransactionEndingDataSource implements DataSource {

  private static final Log log = LogFactory.getLog( TransactionEndingDataSource.class );

  private final DataSource target;

  TransactionEndingDataSource( DataSource target ) {
    this.target = target;
  }

  /** The DataSource this one hands out connections of. */
  DataSource target() {
    return target;
  }

  @Override
  public Connection getConnection() throws SQLException {
    return endingTransactionOnClose( target.getConnection() );
  }

  @Override
  public Connection getConnection( String username, String password ) throws SQLException {
    return endingTransactionOnClose( target.getConnection( username, password ) );
  }

  static Connection endingTransactionOnClose( Connection connection ) {
    return (Connection) Proxy.newProxyInstance( TransactionEndingDataSource.class.getClassLoader(),
      new Class<?>[] { Connection.class }, new Handler( connection ) );
  }

  private static final class Handler implements InvocationHandler {
    private final Connection connection;

    Handler( Connection connection ) {
      this.connection = connection;
    }

    @Override
    public Object invoke( Object proxy, Method method, Object[] args ) throws Throwable {
      String name = method.getName();
      if ( "close".equals( name ) && ( args == null || args.length == 0 ) ) {
        close();
        return null;
      }
      if ( "unwrap".equals( name ) && args != null && args.length == 1 && args[ 0 ] == Connection.class ) {
        return proxy;
      }
      if ( "equals".equals( name ) && args != null && args.length == 1 ) {
        return proxy == args[ 0 ];
      }
      if ( "hashCode".equals( name ) && ( args == null || args.length == 0 ) ) {
        return System.identityHashCode( proxy );
      }
      try {
        return method.invoke( connection, args );
      } catch ( InvocationTargetException e ) {
        throw e.getCause();
      }
    }

    private void close() throws SQLException {
      try {
        if ( !connection.isClosed() && !connection.getAutoCommit() ) {
          connection.rollback();
        }
      } catch ( SQLException e ) {
        // the connection is unusable anyway; closing it is still right, and the pool validates it
        log.debug( "Ending the transaction before returning an Oak connection failed", e );
      } finally {
        connection.close();
      }
    }
  }

  @Override
  public PrintWriter getLogWriter() throws SQLException {
    return target.getLogWriter();
  }

  @Override
  public void setLogWriter( PrintWriter out ) throws SQLException {
    target.setLogWriter( out );
  }

  @Override
  public void setLoginTimeout( int seconds ) throws SQLException {
    target.setLoginTimeout( seconds );
  }

  @Override
  public int getLoginTimeout() throws SQLException {
    return target.getLoginTimeout();
  }

  @Override
  public Logger getParentLogger() throws SQLFeatureNotSupportedException {
    return target.getParentLogger();
  }

  @Override
  public <T> T unwrap( Class<T> iface ) throws SQLException {
    return iface.isInstance( this ) ? iface.cast( this ) : target.unwrap( iface );
  }

  @Override
  public boolean isWrapperFor( Class<?> iface ) throws SQLException {
    return iface.isInstance( this ) || target.isWrapperFor( iface );
  }
}
