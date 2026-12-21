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

package org.pentaho.platform.plugin.services.pipelines;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.scheduler2.IJob;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Who a schedule emails when its pipeline run fails (CWDI-326), kept until the run ends: a schedule that runs once is
 * gone by then. Addresses are personal data, so they stay in a file of this server that only its account can read. The run
 * itself carries a reference, never an address, and none is logged.
 *
 * <p>Only kept while the server sends failure emails: once that is switched off, all are deleted, at the next run or
 * start-up. Otherwise deleted when the end is recorded, and after {@link #KEPT} at the latest. Nothing here can fail a run: without an entry only the administrators get the email. Another server of a
 * cluster has no entry either.
 */
class ScheduledRunRecipients {
  private static final Log logger = LogFactory.getLog( ScheduledRunRecipients.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  static final Duration KEPT = Duration.ofDays( 30 );
  static final List<String> KEYS = List.of( "_SCH_EMAIL_TO", "_SCH_EMAIL_CC", "_SCH_EMAIL_BCC" );
  private static final Object LOCK = new Object();

  private final Supplier<Path> file;
  private final BooleanSupplier mailIsOn;
  private final Supplier<IScheduler> scheduler;

  ScheduledRunRecipients() {
    this( () -> Path.of( PentahoSystem.getApplicationContext().getSolutionPath( "system/pipelines/failure-email-recipients.json" ) ),
      () -> Boolean.parseBoolean( PentahoSystem.getSystemSetting( "scheduler.failure.email.enabled", "false" ) ),
      () -> PentahoSystem.get( IScheduler.class, "IScheduler2", null ) );
  }

  ScheduledRunRecipients( Supplier<Path> file, BooleanSupplier mailIsOn, Supplier<IScheduler> scheduler ) {
    this.file = file;
    this.mailIsOn = mailIsOn;
    this.scheduler = scheduler;
  }

  /** The recipients among a schedule's parameters. */
  static Map<String, Object> of( Map<String, ?> params ) {
    Map<String, Object> recipients = new HashMap<>();
    for ( String key : KEYS ) {
      Object value = params == null ? null : params.get( key );
      if ( value != null && !value.toString().isBlank() ) {
        recipients.put( key, value.toString() );
      }
    }
    return recipients;
  }

  /** Keeps them, and returns the reference to find them by; null when there is nothing to keep. */
  String keep( Map<String, ?> params ) {
    Map<String, Object> recipients = of( params );
    if ( recipients.isEmpty() || !mailIsOn.getAsBoolean() ) {
      deleteOld();
      return null;
    }
    String reference = UUID.randomUUID().toString();
    boolean kept = change( all -> {
      ObjectNode entry = all.putObject( reference ).put( "at", Instant.now().toString() );
      recipients.forEach( ( key, value ) -> entry.put( key, value.toString() ) );
    } );
    return kept ? reference : null;
  }

  /**
   * Who to tell now. A schedule that is still there says it itself, because somebody may have been taken off it since;
   * the kept ones are for a schedule that is gone. Empty when that can't be found out.
   */
  Map<String, Object> now( String reference, String lineage ) {
    if ( !mailIsOn.getAsBoolean() ) {
      return Map.of();
    }
    try {
      IScheduler jobs = scheduler.get();
      if ( jobs != null && lineage != null ) {
        List<IJob> same = jobs.getJobs( job -> job.getJobParams() != null
          && lineage.equals( String.valueOf( job.getJobParams().get( IScheduler.RESERVEDMAPKEY_LINEAGE_ID ) ) ) );
        if ( same != null && !same.isEmpty() ) {
          return of( same.get( 0 ).getJobParams() );
        }
      }
    } catch ( Exception | LinkageError e ) {
      logger.warn( "Couldn't look up a schedule for its failure email, so only the administrators get it: " + e.getClass().getName() );
      return Map.of();
    }
    synchronized ( LOCK ) {
      JsonNode entry = reference == null ? null : read().get( reference );
      Map<String, Object> recipients = new HashMap<>();
      for ( String key : KEYS ) {
        if ( entry != null && entry.hasNonNull( key ) ) {
          recipients.put( key, entry.get( key ).asText() );
        }
      }
      return recipients;
    }
  }

  void delete( String reference ) {
    if ( reference != null ) {
      change( all -> all.remove( reference ) );
    }
  }

  /** Those past their time, or all when no failure emails are sent any more. Also at start-up, for a server without new runs. */
  void deleteOld() {
    if ( Files.exists( path() ) ) {
      change( all -> { } );
    }
  }

  private Path path() {
    return file.get();
  }

  private ObjectNode read() {
    try {
      if ( Files.exists( path() ) && JSON.readTree( Files.readString( path() ) ) instanceof ObjectNode all ) {
        return all;
      }
    } catch ( IOException | RuntimeException e ) {
      // not the message: a JSON error quotes the text, which holds addresses
      logger.warn( "The kept recipients of failure emails can't be read; starting again (" + e.getClass().getName() + ")" );
    }
    return JSON.createObjectNode();
  }

  private boolean change( java.util.function.Consumer<ObjectNode> change ) {
    synchronized ( LOCK ) {
      try {
        ObjectNode all = read();
        change.accept( all );
        if ( !mailIsOn.getAsBoolean() ) {
          all.removeAll();
        }
        Instant oldest = Instant.now().minus( KEPT );
        all.properties().removeIf( e -> !isAfter( e.getValue().path( "at" ).asText(), oldest ) );
        Path target = path();
        if ( all.isEmpty() ) {
          Files.deleteIfExists( target );
          return true;
        }
        Files.createDirectories( target.getParent() );
        Path written = target.resolveSibling( target.getFileName() + ".new" );
        Files.deleteIfExists( written );
        if ( target.getFileSystem().supportedFileAttributeViews().contains( "posix" ) ) {
          Files.createFile( written, PosixFilePermissions.asFileAttribute( PosixFilePermissions.fromString( "rw-------" ) ) );
        }
        Files.writeString( written, all.toString() );
        Files.move( written, target, StandardCopyOption.REPLACE_EXISTING );
        return true;
      } catch ( IOException | RuntimeException e ) {
        logger.warn( "Couldn't keep the recipients of a failure email, so only the administrators will get it (" + e.getClass().getName() + ")" );
        return false;
      }
    }
  }

  private static boolean isAfter( String time, Instant oldest ) {
    try {
      return Instant.parse( time ).isAfter( oldest );
    } catch ( java.time.format.DateTimeParseException e ) {
      return false;
    }
  }
}
