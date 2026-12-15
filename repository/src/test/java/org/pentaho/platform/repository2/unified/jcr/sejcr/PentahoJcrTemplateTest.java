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

package org.pentaho.platform.repository2.unified.jcr.sejcr;

import org.junit.Before;
import org.junit.Test;
import org.springframework.extensions.jcr.JcrCallback;
import org.springframework.extensions.jcr.SessionFactory;
import org.springframework.extensions.jcr.SessionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.jcr.Repository;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-369: a template call gives its session back once, when it is done, unless a transaction owns it. */
public class PentahoJcrTemplateTest {

  private final Session session = mock( Session.class );

  private final PentahoJcrSessionFactory pool = mock( PentahoJcrSessionFactory.class );

  private CredentialsStrategySessionFactory sessionFactory;

  private PentahoJcrTemplate template;

  @Before
  public void before() throws Exception {
    when( pool.getSession( any() ) ).thenReturn( session );
    sessionFactory = new CredentialsStrategySessionFactory( mock( Repository.class ),
      () -> new SimpleCredentials( "suzy", new char[ 0 ] ) );
    sessionFactory.setSessionFactory( pool );
    template = new PentahoJcrTemplate();
    template.setSessionFactory( sessionFactory );
    template.setAllowCreate( true );
  }

  @Test
  public void givesTheSessionBackAfterTheCallback() {
    template.execute( s -> {
      verify( pool, never() ).releaseSession( any(), org.mockito.ArgumentMatchers.anyBoolean() );
      return null;
    }, true );
    verify( pool ).releaseSession( session, true );
    verify( session, never() ).logout();
  }

  @Test
  public void givesItBackWhenTheCallbackFails() {
    try {
      template.execute( (JcrCallback) s -> {
        throw new IllegalStateException( "callback" );
      }, true );
      fail( "the callback's exception is lost" );
    } catch ( RuntimeException expected ) {
      assertNotNull( expected );
    }
    verify( pool ).releaseSession( session, true );
  }

  @Test
  public void aNestedCallGivesBackOnlyItsOwnLoan() {
    template.execute( outer -> {
      template.execute( inner -> null, true );
      verify( pool, times( 1 ) ).releaseSession( session, true );
      return null;
    }, true );
    verify( pool, times( 2 ) ).releaseSession( session, true );
  }

  @Test
  public void leavesATransactionsSessionToTheTransaction() throws Exception {
    Session bound = sessionFactory.getSession();
    TransactionSynchronizationManager.bindResource( sessionFactory, new SessionHolder( bound ) );
    try {
      template.execute( s -> {
        assertSame( bound, s );
        return null;
      }, true );
      template.execute( s -> null, true );
      verify( pool, never() ).releaseSession( any(), org.mockito.ArgumentMatchers.anyBoolean() );
    } finally {
      TransactionSynchronizationManager.unbindResource( sessionFactory );
    }
    bound.logout();
    verify( pool ).releaseSession( session, false );
    bound.logout();
    verify( pool, times( 1 ) ).releaseSession( any(), org.mockito.ArgumentMatchers.anyBoolean() );
  }

  @Test
  public void aReadOnlyTransactionsSessionCanBeUsedAgain() throws Exception {
    Session bound = sessionFactory.getSession();
    TransactionSynchronizationManager.setCurrentTransactionReadOnly( true );
    try {
      bound.logout();
    } finally {
      TransactionSynchronizationManager.setCurrentTransactionReadOnly( false );
    }
    verify( pool ).releaseSession( session, true );
  }

  @Test
  public void aSessionFromAnotherFactoryIsLeftAlone() throws Exception {
    Session plain = mock( Session.class );
    SessionFactory other = mock( SessionFactory.class );
    when( other.getSession() ).thenReturn( plain );
    template.setSessionFactory( other );
    assertEquals( "done", template.execute( s -> "done", true ) );
    verify( plain, never() ).logout();
  }
}
