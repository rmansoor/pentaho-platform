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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.transaction;

import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.repository2.unified.jcr.JcrRollback;
import org.springframework.extensions.jcr.SessionFactory;
import org.springframework.extensions.jcr.SessionFactoryUtils;
import org.springframework.extensions.jcr.SessionHolder;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.ResourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Transactions for the repository on Oak (CWBA-124), in place of Jackrabbit's XA LocalTransactionManager: Oak has no
 * XA and no transaction spanning several saves. The chosen model is "save as you go, plus cleanup":
 * <ul>
 * <li>a transaction binds one session (every JcrTemplate in it uses that session, as with LocalTransactionManager);
 * </li>
 * <li>saves inside it commit at once, as Oak requires (versioning needs saved state);</li>
 * <li>commit saves what is still pending (read-only transactions discard it instead);</li>
 * <li>rollback discards unsaved changes, then runs the {@link JcrRollback} actions the writes registered, newest
 * first, saving after each, to undo what they had already committed.</li>
 * </ul>
 * Undo is best effort: a failing action is logged and the rest still run. Nested PROPAGATION_REQUIRED calls join the
 * transaction and its log. PROPAGATION_REQUIRES_NEW and NOT_SUPPORTED suspend it: its session and log are set aside
 * and come back when the inner work is done (the lifecycle managers use REQUIRES_NEW). A session bound to the thread
 * outside any transaction is used by the transaction, and left bound and open afterwards.
 * <p>
 * Isolation differs from Jackrabbit 2's XA: other sessions see an operation's saved steps before it ends, and a crash
 * in the middle leaves it half done (the undo runs in the process). See the Oak upgrade notes.
 */
public class OakTransactionManager extends AbstractPlatformTransactionManager implements ResourceTransactionManager {

  private static final Log logger = LogFactory.getLog( OakTransactionManager.class );

  private SessionFactory sessionFactory;

  public OakTransactionManager() {
    setNestedTransactionAllowed( false );
  }

  public OakTransactionManager( SessionFactory sessionFactory ) {
    this();
    this.sessionFactory = sessionFactory;
  }

  public void setSessionFactory( SessionFactory sessionFactory ) {
    this.sessionFactory = sessionFactory;
  }

  @Override
  public Object getResourceFactory() {
    return sessionFactory;
  }

  /** The state of one transaction. */
  private static final class Transaction {
    SessionHolder holder;
    boolean newHolder;
    boolean rollbackOnly;
  }

  @Override
  protected Object doGetTransaction() {
    Transaction tx = new Transaction();
    tx.holder = (SessionHolder) TransactionSynchronizationManager.getResource( sessionFactory );
    return tx;
  }

  @Override
  protected boolean isExistingTransaction( Object transaction ) {
    return ( (Transaction) transaction ).holder != null && JcrRollback.isActive();
  }

  @Override
  protected void doBegin( Object transaction, TransactionDefinition definition ) {
    Transaction tx = (Transaction) transaction;
    if ( tx.holder != null ) {
      // a session bound outside a transaction: the transaction uses it and leaves it as it was
      tx.newHolder = false;
      JcrRollback.bind();
      return;
    }
    try {
      Session session = sessionFactory.getSession();
      tx.holder = new SessionHolder( session );
      tx.holder.setSynchronizedWithTransaction( true );
      tx.newHolder = true;
      TransactionSynchronizationManager.bindResource( sessionFactory, tx.holder );
      JcrRollback.bind();
    } catch ( RepositoryException e ) {
      throw new TransactionSystemException( "Could not open a repository session for the transaction", e );
    }
  }

  /** What a suspended transaction set aside: its session and its undo log. */
  private static final class Suspended {
    final Object holder;
    final JcrRollback.Log log;

    Suspended( Object holder, JcrRollback.Log log ) {
      this.holder = holder;
      this.log = log;
    }
  }

  @Override
  protected Object doSuspend( Object transaction ) {
    ( (Transaction) transaction ).holder = null;
    Object holder = TransactionSynchronizationManager.unbindResourceIfPossible( sessionFactory );
    return new Suspended( holder, JcrRollback.unbind() );
  }

  @Override
  protected void doResume( Object transaction, Object suspendedResources ) {
    Suspended suspended = (Suspended) suspendedResources;
    if ( suspended.holder != null ) {
      TransactionSynchronizationManager.bindResource( sessionFactory, suspended.holder );
    }
    JcrRollback.rebind( suspended.log );
  }

  @Override
  protected void doCommit( DefaultTransactionStatus status ) throws TransactionException {
    Session session = ( (Transaction) status.getTransaction() ).holder.getSession();
    try {
      if ( session.hasPendingChanges() ) {
        if ( status.isReadOnly() ) {
          session.refresh( false );
        } else {
          session.save();
        }
      }
    } catch ( RepositoryException e ) {
      // what had been saved already stays; undo it as a rollback would
      undo( session );
      throw new TransactionSystemException( "Could not commit the repository transaction", e );
    }
  }

  @Override
  protected void doRollback( DefaultTransactionStatus status ) throws TransactionException {
    undo( ( (Transaction) status.getTransaction() ).holder.getSession() );
  }

  /** Discards unsaved changes, then runs the undo actions newest first. */
  private void undo( Session session ) {
    try {
      session.refresh( false );
    } catch ( RepositoryException e ) {
      logger.error( "Could not discard unsaved repository changes", e );
    }
    JcrRollback.Log log = JcrRollback.unbind();
    if ( log == null ) {
      return;
    }
    for ( JcrRollback.Entry entry : log.newestFirst() ) {
      try {
        entry.run( session );
        session.save();
      } catch ( RepositoryException | RuntimeException e ) {
        logger.error( "Could not undo a repository write on rollback: " + entry.getDescription(), e );
        try {
          session.refresh( false );
        } catch ( RepositoryException ignored ) {
          // keep going with the other actions
        }
      }
    }
  }

  @Override
  protected void doSetRollbackOnly( DefaultTransactionStatus status ) {
    ( (Transaction) status.getTransaction() ).rollbackOnly = true;
    ( (Transaction) status.getTransaction() ).holder.setRollbackOnly();
  }

  @Override
  protected void doCleanupAfterCompletion( Object transaction ) {
    Transaction tx = (Transaction) transaction;
    JcrRollback.unbind();
    if ( tx.newHolder ) {
      TransactionSynchronizationManager.unbindResourceIfPossible( sessionFactory );
      Session session = tx.holder.getSession();
      tx.holder.clear();
      SessionFactoryUtils.releaseSession( session, sessionFactory );
      if ( session.isLive() ) {
        session.logout();
      }
    }
  }
}
