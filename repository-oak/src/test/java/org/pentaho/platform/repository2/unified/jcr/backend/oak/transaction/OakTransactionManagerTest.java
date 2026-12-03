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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.UUID;

import javax.jcr.Node;
import javax.jcr.Repository;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.jcr.version.VersionManager;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.JcrRollback;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.OakRepositoryBackend;
import org.springframework.extensions.jcr.JcrTemplate;
import org.springframework.extensions.jcr.SessionFactory;
import org.springframework.extensions.jcr.SessionHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * "Save as you go, plus cleanup" on Oak (CWBA-124), through the same Spring JCR template and transaction template
 * Pentaho uses.
 */
@SuppressWarnings( "nls" )
public class OakTransactionManagerTest {

  private OakRepositoryBackend backend;

  private Repository repository;

  private JcrTemplate jcr;

  private TransactionTemplate tx;

  private TransactionTemplate readOnlyTx;

  @Before
  public void setUp() throws Exception {
    JdbcDataSource ds = new JdbcDataSource();
    ds.setURL( "jdbc:h2:mem:oak-tx-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
    backend = new OakRepositoryBackend();
    backend.setDataSource( ds );
    repository = backend.start();
    SessionFactory sessions = new SessionFactory() {
      @Override
      public Session getSession() throws RepositoryException {
        return org.pentaho.platform.repository2.unified.jcr.backend.oak.OakTestSessions.system( repository );
      }

      @Override
      public SessionHolder getSessionHolder( Session session ) {
        return new SessionHolder( session );
      }
    };
    jcr = new JcrTemplate( sessions );
    jcr.setAllowCreate( true );
    OakTransactionManager manager = new OakTransactionManager( sessions );
    tx = new TransactionTemplate( manager );
    readOnlyTx = new TransactionTemplate( manager );
    readOnlyTx.setReadOnly( true );
  }

  @After
  public void tearDown() {
    backend.stop();
  }

  private boolean exists( String path ) throws Exception {
    Session s = org.pentaho.platform.repository2.unified.jcr.backend.oak.OakTestSessions.system( repository );
    try {
      return s.nodeExists( path );
    } finally {
      s.logout();
    }
  }

  private static RuntimeException fail( String why ) {
    return new IllegalStateException( why );
  }

  @Test
  public void oneSessionPerTransactionAndCommitSavesWhatIsPending() throws Exception {
    tx.execute( status -> {
      jcr.execute( s -> s.getRootNode().addNode( "pending", "nt:unstructured" ) );
      // same session: the second call sees the first one's unsaved node
      assertTrue( (Boolean) jcr.execute( s -> s.nodeExists( "/pending" ) ) );
      return null;
    } );
    assertTrue( "saved on commit", exists( "/pending" ) );
  }

  @Test
  public void readOnlyTransactionsDiscardWhatIsPending() throws Exception {
    readOnlyTx.execute( status -> jcr.execute( s -> s.getRootNode().addNode( "stray", "nt:unstructured" ) ) );
    assertFalse( exists( "/stray" ) );
  }

  @Test
  public void rollbackDiscardsUnsavedChanges() throws Exception {
    expectFailure( () -> tx.execute( status -> {
      jcr.execute( s -> s.getRootNode().addNode( "unsaved", "nt:unstructured" ) );
      throw fail( "later step fails" );
    } ) );
    assertFalse( exists( "/unsaved" ) );
  }

  @Test
  public void rollbackUndoesARegisteredCommittedStep() throws Exception {
    expectFailure( () -> tx.execute( status -> {
      jcr.execute( s -> {
        Node n = s.getRootNode().addNode( "created", "nt:unstructured" );
        s.save();
        JcrRollback.removeOnRollback( n.getIdentifier() );
        return null;
      } );
      throw fail( "later step fails" );
    } ) );
    assertFalse( "the committed create is undone", exists( "/created" ) );
  }

  @Test
  public void anUnregisteredCommittedStepStays() throws Exception {
    // the limit of "save as you go": only registered steps are undone
    expectFailure( () -> tx.execute( status -> {
      jcr.execute( s -> {
        s.getRootNode().addNode( "kept", "nt:unstructured" );
        s.save();
        return null;
      } );
      throw fail( "later step fails" );
    } ) );
    assertTrue( exists( "/kept" ) );
  }

  @Test
  public void rollbackUndoesCopyAndMoveNewestFirst() throws Exception {
    jcr.execute( s -> {
      s.getRootNode().addNode( "a", "nt:unstructured" ).addNode( "file", "nt:unstructured" );
      s.getRootNode().addNode( "b", "nt:unstructured" );
      s.save();
      return null;
    } );
    expectFailure( () -> tx.execute( status -> {
      jcr.execute( s -> {
        // as JcrRepositoryFileDao#internalCopyOrMove does
        s.getWorkspace().copy( "/a/file", "/b/copy" );
        JcrRollback.removePathOnRollback( "/b/copy" );
        s.getWorkspace().move( "/a/file", "/b/moved" );
        JcrRollback.onRollback( "move back", x -> x.getWorkspace().move( "/b/moved", "/a/file" ) );
        return null;
      } );
      throw fail( "later step fails" );
    } ) );
    assertTrue( "moved back", exists( "/a/file" ) );
    assertFalse( exists( "/b/moved" ) );
    assertFalse( "copy removed", exists( "/b/copy" ) );
  }

  @Test
  public void rollbackUndoesARestore() throws Exception {
    jcr.execute( s -> {
      Node n = s.getRootNode().addNode( "report", "nt:unstructured" );
      n.addMixin( "mix:versionable" );
      n.setProperty( "rev", 1 );
      s.save();
      VersionManager vm = s.getWorkspace().getVersionManager();
      vm.checkin( "/report" );
      vm.checkout( "/report" );
      n.setProperty( "rev", 2 );
      s.save();
      vm.checkin( "/report" );
      return null;
    } );
    String first = (String) jcr.execute( s -> {
      javax.jcr.version.VersionIterator it =
        s.getWorkspace().getVersionManager().getVersionHistory( "/report" ).getAllVersions();
      it.nextVersion(); // root version
      return it.nextVersion().getName();
    } );
    expectFailure( () -> tx.execute( status -> {
      jcr.execute( s -> {
        // as JcrRepositoryFileDao#restoreFileAtVersion does
        VersionManager vm = s.getWorkspace().getVersionManager();
        String previous = vm.getBaseVersion( "/report" ).getName();
        JcrRollback.onRollback( "restore back", x -> x.getWorkspace().getVersionManager().restore( "/report",
          previous, true ) );
        vm.restore( "/report", first, true );
        return null;
      } );
      throw fail( "later step fails" );
    } ) );
    long rev = (Long) jcr.execute( s -> s.getNode( "/report" ).getProperty( "rev" ).getLong() );
    assertEquals( "back at the version the restore replaced", 2L, rev );
  }

  @Test
  public void outsideAnOakTransactionNothingIsRecorded() {
    assertFalse( JcrRollback.isActive() );
    JcrRollback.onRollback( "ignored", s -> {
      throw new AssertionError( "never run" );
    } );
    assertFalse( JcrRollback.isActive() );
  }

  /** PROPAGATION_REQUIRES_NEW inside a transaction: its own session and undo log; the outer one comes back after. */
  @Test
  public void requiresNewSuspendsTheOuterTransaction() throws Exception {
    TransactionTemplate requiresNew = new TransactionTemplate( tx.getTransactionManager() );
    requiresNew.setPropagationBehavior( org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW );
    expectFailure( () -> tx.execute( status -> {
      jcr.execute( s -> {
        Node n = s.getRootNode().addNode( "outer", "nt:unstructured" );
        s.save();
        JcrRollback.removeOnRollback( n.getIdentifier() );
        s.getRootNode().addNode( "outerUnsaved", "nt:unstructured" );
        return null;
      } );
      requiresNew.execute( inner -> jcr.execute( s -> {
        assertFalse( "the inner transaction has its own session", s.nodeExists( "/outerUnsaved" ) );
        Node n = s.getRootNode().addNode( "inner", "nt:unstructured" );
        s.save();
        JcrRollback.removeOnRollback( n.getIdentifier() );
        return null;
      } ) );
      assertTrue( "resumed: the outer session again", (Boolean) jcr.execute( s -> s.nodeExists( "/outerUnsaved" ) ) );
      throw fail( "the outer transaction fails after the inner one committed" );
    } ) );
    assertFalse( "the outer step is undone", exists( "/outer" ) );
    assertTrue( "the inner transaction committed on its own", exists( "/inner" ) );
  }

  /** PROPAGATION_NOT_SUPPORTED inside a transaction runs outside it, then the transaction resumes. */
  @Test
  public void notSupportedRunsOutsideTheTransaction() throws Exception {
    TransactionTemplate notSupported = new TransactionTemplate( tx.getTransactionManager() );
    notSupported.setPropagationBehavior(
      org.springframework.transaction.TransactionDefinition.PROPAGATION_NOT_SUPPORTED );
    tx.execute( status -> {
      notSupported.execute( inner -> {
        assertFalse( "no undo log outside the transaction", JcrRollback.isActive() );
        return null;
      } );
      assertTrue( "resumed", JcrRollback.isActive() );
      return null;
    } );
  }

  /** A session bound outside a transaction (no undo log): the transaction uses it and leaves it bound and open. */
  @Test
  public void aSessionBoundOutsideATransactionIsUsedNotReplaced() throws Exception {
    Object factory = ( (OakTransactionManager) tx.getTransactionManager() ).getResourceFactory();
    Session bound = org.pentaho.platform.repository2.unified.jcr.backend.oak.OakTestSessions.system( repository );
    TransactionSynchronizationManager.bindResource( factory, new SessionHolder( bound ) );
    try {
      bound.getRootNode().addNode( "boundUnsaved", "nt:unstructured" );
      tx.execute( status -> {
        assertTrue( "the bound session", (Boolean) jcr.execute( s -> s.nodeExists( "/boundUnsaved" ) ) );
        jcr.execute( s -> s.getRootNode().addNode( "viaBound", "nt:unstructured" ) );
        return null;
      } );
      assertTrue( "committed", exists( "/viaBound" ) );
      assertTrue( "still bound", TransactionSynchronizationManager.hasResource( factory ) );
      assertTrue( "still open", bound.isLive() );
      assertFalse( "no undo log left behind", JcrRollback.isActive() );
    } finally {
      TransactionSynchronizationManager.unbindResourceIfPossible( factory );
      bound.logout();
    }
  }

  private interface Body {
    void run();
  }

  private static void expectFailure( Body body ) {
    try {
      body.run();
      org.junit.Assert.fail( "expected the transaction to fail" );
    } catch ( IllegalStateException expected ) {
      // rolled back
    }
  }
}
