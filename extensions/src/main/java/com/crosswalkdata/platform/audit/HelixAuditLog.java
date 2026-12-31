/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.audit;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import com.crosswalkdata.platform.api.audit.AuditEvent;
import com.crosswalkdata.platform.api.audit.IAuditLog;
import org.pentaho.platform.api.data.IDBDatasourceService;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.springframework.security.core.context.SecurityContextHolder;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * The server's {@link IAuditLog} (CWBA-1020): events go to the {@code helix.audit} log at once and to the
 * {@code HELIX_AUDIT} table in the background, in batches, so recording never waits on the database. When the queue is
 * full the oldest waiting events are dropped, with a warning. Entries older than the retention (an administrator's
 * setting, 180 days by default) are removed once a day.
 */
public class HelixAuditLog implements IAuditLog {

  private static final Log LOG = LogFactory.getLog( "helix.audit" );
  private static final Log WARN = LogFactory.getLog( HelixAuditLog.class );

  public static final String RETENTION_DAYS = "retentionDays";
  public static final int DEFAULT_RETENTION_DAYS = 180;
  public static final int MIN_RETENTION_DAYS = 1;
  public static final int MAX_RETENTION_DAYS = 3650;
  /** The database the trail lives in: the platform's own (Hibernate), unless set otherwise. */
  static final String JNDI_SETTING = "helix.audit.jndi";

  static final int QUEUE_SIZE = 10_000;
  static final int BATCH_SIZE = 500;
  private static final long DAY = TimeUnit.DAYS.toMillis( 1 );
  private static final long WARN_EVERY = TimeUnit.MINUTES.toMillis( 1 );

  private final Supplier<AuditStore> storeSupplier;
  private final BlockingDeque<AuditEvent> queue;
  private final AtomicLong dropped = new AtomicLong();
  /** Dropped events not yet noted in the store (guarded by flush). */
  private long unrecordedGap;
  private volatile AuditStore store;
  private volatile ScheduledExecutorService worker;
  private volatile long lastWarning;

  /** As Spring makes it: the store in the platform database, a background writer started on first use. */
  public HelixAuditLog() {
    this( HelixAuditLog::platformStore, QUEUE_SIZE );
  }

  HelixAuditLog( Supplier<AuditStore> storeSupplier, int queueSize ) {
    this.storeSupplier = storeSupplier;
    this.queue = new LinkedBlockingDeque<>( queueSize );
  }

  private static AuditStore platformStore() {
    try {
      // CWBA-1198: looking the data source up reads the repository, so as the system, not as whoever is on this thread
      return SecurityHelper.getInstance().runAsSystem( () -> {
        IDBDatasourceService datasources = PentahoSystem.get( IDBDatasourceService.class );
        return new AuditStore( datasources.getDataSource( System.getProperty( JNDI_SETTING, "Hibernate" ) ) );
      } );
    } catch ( Exception e ) {
      throw new IllegalStateException( "The audit trail's database is not available", e );
    }
  }

  AuditStore store() {
    AuditStore s = store;
    if ( s == null ) {
      synchronized ( this ) {
        if ( store == null ) {
          store = storeSupplier.get();
        }
        s = store;
      }
    }
    return s;
  }

  @Override
  public void record( AuditEvent event ) {
    if ( event == null ) {
      return;
    }
    LOG.info( event );
    while ( !queue.offerLast( event ) ) {
      if ( queue.pollFirst() != null ) {
        dropped.incrementAndGet();
      }
    }
    start();
  }

  private void start() {
    if ( worker == null ) {
      synchronized ( this ) {
        if ( worker == null ) {
          ScheduledExecutorService w = Executors.newSingleThreadScheduledExecutor( r -> {
            // CWBA-1198: a new thread inherits the session and login of the thread that first records, often a
            // runAsSystem session that is destroyed right after; the writer must not keep using it
            Thread t = new Thread( () -> {
              PentahoSessionHolder.removeSession();
              SecurityContextHolder.clearContext();
              r.run();
            }, "helix-audit-writer" );
            t.setDaemon( true );
            return t;
          } );
          w.scheduleWithFixedDelay( this::flushQuietly, 1, 1, TimeUnit.SECONDS );
          w.scheduleWithFixedDelay( this::purgeQuietly, 1, 24 * 60, TimeUnit.MINUTES );
          worker = w;
        }
      }
    }
  }

  /** Writes what is waiting, in batches; returns how many were written. */
  synchronized int flush() {
    if ( queue.isEmpty() && dropped.get() == 0 && unrecordedGap == 0 ) {
      return 0;
    }
    AuditStore target;
    try {
      target = store();
    } catch ( RuntimeException e ) {
      // CWBA-1198: not reachable yet (e.g. during start-up): what is waiting stays queued for the next flush
      warn( "The audit trail's database is not available yet; " + queue.size() + " entries wait: " + e.getMessage() );
      return 0;
    }
    int written = 0;
    List<AuditEvent> batch = new ArrayList<>( BATCH_SIZE );
    while ( queue.drainTo( batch, BATCH_SIZE ) > 0 ) {
      try {
        target.insert( batch );
        written += batch.size();
      } catch ( SQLException | RuntimeException e ) {
        dropped.addAndGet( batch.size() );
        warn( "Could not write " + batch.size() + " audit entries: " + e.getMessage() );
      }
      batch.clear();
    }
    long lost = dropped.getAndSet( 0 );
    if ( lost > 0 ) {
      warn( lost + " audit entries were dropped (queue full or database unavailable); they are in the helix.audit log" );
      unrecordedGap += lost;
    }
    if ( unrecordedGap > 0 ) {
      // CWBA-1020: the gap shows in the audit itself, as one entry, once the store takes writes again
      AuditEvent gap = AuditEvent.of( AuditEvent.SECURITY ).actor( "system" ).outcome( AuditEvent.Outcome.FAILED )
        .target( "audit trail" ).detail( unrecordedGap + " audit events dropped; they are in the server's helix.audit log" )
        .build();
      try {
        target.insert( List.of( gap ) );
        unrecordedGap = 0;
      } catch ( SQLException | RuntimeException e ) {
        // still unavailable: tried again on the next drain, the count kept
      }
    }
    return written;
  }

  private void flushQuietly() {
    try {
      flush();
    } catch ( RuntimeException e ) {
      warn( "Audit writer: " + e.getMessage() );
    }
  }

  /** Removes the entries older than the retention; returns how many. */
  int purge() throws SQLException {
    return store().deleteOlderThan( System.currentTimeMillis() - retentionDays() * DAY );
  }

  private void purgeQuietly() {
    try {
      int removed = purge();
      if ( removed > 0 ) {
        WARN.info( "Removed " + removed + " audit entries older than " + retentionDays() + " days" );
      }
    } catch ( SQLException | RuntimeException e ) {
      warn( "Could not remove old audit entries: " + e.getMessage() );
    }
  }

  private void warn( String message ) {
    long now = System.currentTimeMillis();
    if ( now - lastWarning >= WARN_EVERY ) {
      lastWarning = now;
      WARN.warn( message );
    }
  }

  // --- for the Audit page

  public AuditStore.Page find( AuditStore.Query q, int offset, int limit, int countCap ) throws SQLException {
    flush(); // so what was just done is on the page
    return store().find( q, offset, limit, countCap );
  }

  public int forEach( AuditStore.Query q, int max, java.util.function.Consumer<AuditEvent> each ) throws SQLException {
    flush();
    return store().forEach( q, max, each );
  }

  /** The retention in days: the administrator's setting, or the default. */
  public int retentionDays() {
    try {
      String value = store().getSetting( RETENTION_DAYS );
      if ( value != null ) {
        int days = Integer.parseInt( value.trim() );
        if ( days >= MIN_RETENTION_DAYS && days <= MAX_RETENTION_DAYS ) {
          return days;
        }
      }
    } catch ( SQLException | RuntimeException e ) {
      warn( "Could not read the audit retention: " + e.getMessage() );
    }
    return DEFAULT_RETENTION_DAYS;
  }

  /** @throws IllegalArgumentException when {@code days} is out of range */
  public void setRetentionDays( int days ) throws SQLException {
    if ( days < MIN_RETENTION_DAYS || days > MAX_RETENTION_DAYS ) {
      throw new IllegalArgumentException( "retentionDays must be between " + MIN_RETENTION_DAYS + " and "
        + MAX_RETENTION_DAYS );
    }
    store().setSetting( RETENTION_DAYS, Integer.toString( days ) );
  }

  /** Spring's destroy method: writes what is waiting and stops the writer. */
  public void shutdown() {
    ScheduledExecutorService w = worker;
    if ( w != null ) {
      w.shutdown();
    }
    flushQuietly();
  }
}
