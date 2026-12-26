/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU General Public License, version 2 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/gpl-2.0.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 *
 * Copyright (c) 2002-2021 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.repository2.unified.jcr.sejcr;

import com.google.common.base.Ticker;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.extensions.jcr.SessionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.jcr.Credentials;
import javax.jcr.Repository;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class PentahoJcrTemplateTest {

  private SessionFakes fakes;
  private GuavaCachePoolPentahoJcrSessionFactory pool;
  private CredentialsStrategySessionFactory sessionFactory;
  private PentahoJcrTemplate template;

  @Before public void before() throws RepositoryException {
    fakes = new SessionFakes();
    pool = new GuavaCachePoolPentahoJcrSessionFactory( fakes.repository, null, null, Ticker.systemTicker(),
      name -> null );
    CredentialsStrategy strategy = mock( CredentialsStrategy.class );
    when( strategy.getCredentials() ).thenReturn( new SimpleCredentials( "joe", new char[ 0 ] ) );
    sessionFactory = new CredentialsStrategySessionFactory( fakes.repository, strategy );
    sessionFactory.setSessionFactory( pool );
    template = new PentahoJcrTemplate();
    template.setSessionFactory( sessionFactory );
    template.setAllowCreate( true );
  }

  @After public void after() {
    pool.clear();
  }

  private static int loans( Session session ) {
    return PooledSessionLoan.of( session ).getPooled().getLoanCount();
  }

  @Test public void givesTheSessionBackAfterTheCallback() {
    AtomicReference<Session> seen = new AtomicReference<>();
    Object result = template.execute( session -> {
      seen.set( session );
      assertEquals( 1, loans( session ) );
      return "done";
    }, true );

    assertEquals( "done", result );
    assertEquals( 0, loans( seen.get() ) );
  }

  @Test public void givesTheSessionBackWhenTheCallbackThrows() {
    AtomicReference<Session> seen = new AtomicReference<>();
    assertThrows( DataAccessException.class, () -> template.execute( session -> {
      seen.set( session );
      throw new RepositoryException( "boom" );
    }, true ) );
    assertEquals( 0, loans( seen.get() ) );

    assertThrows( IllegalStateException.class, () -> template.execute( session -> {
      seen.set( session );
      throw new IllegalStateException( "boom" );
    }, true ) );
    assertEquals( 0, loans( seen.get() ) );
  }

  @Test public void aNestedCallGivesBackOnlyItsOwnLoan() {
    template.execute( outer -> {
      assertEquals( 1, loans( outer ) );
      template.execute( inner -> {
        assertEquals( 2, loans( inner ) );
        return null;
      }, true );
      assertEquals( 1, loans( outer ) );
      assertEquals( true, outer.isLive() );
      return null;
    }, true );
  }

  @Test public void leavesATransactionsSessionToTheTransaction() throws Exception {
    Session txSession = sessionFactory.getSession();
    TransactionSynchronizationManager.bindResource( sessionFactory, new SessionHolder( txSession ) );
    try {
      template.execute( session -> {
        assertSame( txSession, session );
        return null;
      }, true );
      assertEquals( 1, loans( txSession ) );
    } finally {
      TransactionSynchronizationManager.unbindResource( sessionFactory );
    }
    txSession.logout();
    assertEquals( 0, loans( txSession ) );
  }

  @Test public void leavesSessionsFromAnotherFactoryAlone() throws Exception {
    SessionFakes otherFakes = new SessionFakes();
    GuavaCachePoolPentahoJcrSessionFactory otherPool = new GuavaCachePoolPentahoJcrSessionFactory(
      otherFakes.repository, null, null, Ticker.systemTicker(), name -> null );
    Credentials creds = new SimpleCredentials( "joe", new char[ 0 ] );
    Session foreign = otherPool.getSession( creds );
    // this template's factory hands out a loan taken from another pool
    sessionFactory.setSessionFactory( c -> foreign );

    template.execute( session -> null, true );
    assertEquals( 1, loans( foreign ) );

    // a session that is not a loan at all
    Session plain = mock( Session.class );
    sessionFactory.setSessionFactory( c -> plain );
    assertNotNull( template.execute( session -> session, true ) );
    verify( plain, never() ).logout();
    foreign.logout();
    otherPool.clear();
  }
}
