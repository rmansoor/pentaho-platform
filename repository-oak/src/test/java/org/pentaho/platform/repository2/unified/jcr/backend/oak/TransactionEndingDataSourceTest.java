/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.jcr.backend.oak;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.junit.Test;
import org.mockito.InOrder;

/** CWBA-1398: a connection Oak closes with a transaction open goes back to the pool with it ended. */
@SuppressWarnings( "nls" )
public class TransactionEndingDataSourceTest {

  private final Connection connection = mock( Connection.class );

  private Connection taken() throws SQLException {
    DataSource pool = mock( DataSource.class );
    when( pool.getConnection() ).thenReturn( connection );
    return new TransactionEndingDataSource( pool ).getConnection();
  }

  @Test
  public void anOpenTransactionIsRolledBackBeforeTheConnectionGoesBack() throws Exception {
    when( connection.getAutoCommit() ).thenReturn( false );
    taken().close();
    InOrder order = inOrder( connection );
    order.verify( connection ).rollback();
    order.verify( connection ).close();
  }

  @Test
  public void anAutocommitConnectionIsOnlyClosed() throws Exception {
    when( connection.getAutoCommit() ).thenReturn( true );
    taken().close();
    verify( connection, never() ).rollback();
    verify( connection ).close();
  }

  @Test
  public void aFailedRollbackStillClosesTheConnection() throws Exception {
    when( connection.getAutoCommit() ).thenReturn( false );
    doThrow( new SQLException( "broken" ) ).when( connection ).rollback();
    taken().close();
    verify( connection ).close();
  }

  @Test
  public void anAlreadyClosedConnectionIsNotRolledBack() throws Exception {
    when( connection.isClosed() ).thenReturn( true );
    taken().close();
    verify( connection, never() ).rollback();
  }

  @Test
  public void everythingElseGoesToTheConnection() throws Exception {
    Connection c = taken();
    c.setReadOnly( true );
    c.commit();
    verify( connection ).setReadOnly( true );
    verify( connection ).commit();

    doThrow( new SQLException( "refused" ) ).when( connection ).setAutoCommit( false );
    try {
      c.setAutoCommit( false );
      fail( "the driver's exception, as it is" );
    } catch ( SQLException expected ) {
      assertTrue( expected.getMessage().contains( "refused" ) );
    }
  }

  @Test
  public void unwrapsToItselfOrThePool() throws Exception {
    DataSource pool = mock( DataSource.class );
    TransactionEndingDataSource ds = new TransactionEndingDataSource( pool );
    assertSame( ds, ds.unwrap( TransactionEndingDataSource.class ) );
    assertSame( pool, ds.target() );
  }

  @Test
  public void theCollationMessageSaysHowToCreateTheDatabase() {
    String message = OakRepositoryBackend.postgresCollationMessage( "en_US.utf8", "oak_nodes" );
    assertTrue( message, message.contains( "en_US.utf8" ) );
    assertTrue( message, message.contains( "LC_COLLATE = 'C'" ) );
    assertTrue( message, message.contains( "TEMPLATE = template0" ) );
  }
}
