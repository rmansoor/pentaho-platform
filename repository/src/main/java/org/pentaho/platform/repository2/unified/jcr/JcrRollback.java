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

package org.pentaho.platform.repository2.unified.jcr;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import javax.jcr.ItemNotFoundException;
import javax.jcr.PathNotFoundException;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Undo actions for repository writes that commit in several steps (CWBA-124). On Jackrabbit 2 a write runs in one XA
 * transaction and a failure undoes all of it; Oak has no such transactions, and each save commits at once (versioning
 * needs that: checkin refuses unsaved changes). So a multi-step write registers, after each step that commits, how to
 * undo it; if the transaction rolls back, the Oak transaction manager runs these actions, newest first.
 * <p>
 * Actions are only recorded while a transaction manager that runs them has {@link #bind() bound} a log; otherwise
 * (Jackrabbit 2, whose XA rollback already undoes everything) registering does nothing. Undo is best effort: it can
 * fail, and a crash between a step and the rollback leaves the step in place.
 */
public final class JcrRollback {

  /** One undo action, run with the transaction's session after its unsaved changes are discarded. */
  @FunctionalInterface
  public interface Action {
    void run( Session session ) throws RepositoryException;
  }

  /** A described action. */
  public static final class Entry {
    private final String description;
    private final Action action;

    Entry( String description, Action action ) {
      this.description = description;
      this.action = action;
    }

    public String getDescription() {
      return description;
    }

    public void run( Session session ) throws RepositoryException {
      action.run( session );
    }

    @Override
    public String toString() {
      return description;
    }
  }

  /** The actions of one transaction. */
  public static final class Log {
    private final Deque<Entry> entries = new ArrayDeque<>();

    void add( Entry entry ) {
      entries.push( entry );
    }

    /** @return the actions, newest first */
    public List<Entry> newestFirst() {
      return new ArrayList<>( entries );
    }
  }

  private JcrRollback() {
  }

  /** Whether undo actions are being recorded (an Oak transaction is active). */
  public static boolean isActive() {
    return TransactionSynchronizationManager.hasResource( JcrRollback.class );
  }

  /** Registers an undo action, if a log is bound; does nothing otherwise. */
  public static void onRollback( String description, Action action ) {
    Log log = (Log) TransactionSynchronizationManager.getResource( JcrRollback.class );
    if ( log != null ) {
      log.add( new Entry( description, action ) );
    }
  }

  /** Undo a node creation: remove the node, if it is still there. */
  public static void removeOnRollback( final String identifier ) {
    if ( !isActive() ) {
      return;
    }
    onRollback( "remove " + identifier, session -> {
      try {
        session.getNodeByIdentifier( identifier ).remove();
      } catch ( ItemNotFoundException gone ) {
        // already gone
      }
    } );
  }

  /** Undo a copy: remove the node at the destination path, if it is still there. */
  public static void removePathOnRollback( final String absPath ) {
    if ( !isActive() ) {
      return;
    }
    onRollback( "remove " + absPath, session -> {
      try {
        session.getNode( absPath ).remove();
      } catch ( PathNotFoundException gone ) {
        // already gone
      }
    } );
  }

  /** For transaction managers: start recording for the current transaction. */
  public static Log bind() {
    Log log = new Log();
    TransactionSynchronizationManager.bindResource( JcrRollback.class, log );
    return log;
  }

  /** For transaction managers: resume recording into a log set aside by {@link #unbind} (a suspended transaction). */
  public static void rebind( Log log ) {
    if ( log != null ) {
      TransactionSynchronizationManager.bindResource( JcrRollback.class, log );
    }
  }

  /** For transaction managers: stop recording; returns the log, or null if none was bound. */
  public static Log unbind() {
    return (Log) TransactionSynchronizationManager.unbindResourceIfPossible( JcrRollback.class );
  }
}
