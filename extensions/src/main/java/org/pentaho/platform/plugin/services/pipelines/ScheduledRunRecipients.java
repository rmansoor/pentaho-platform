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
 * gone by then. The run itself carries a reference, never an address, and none is logged.
 *
 * <p>Kept in the repository, so that any server of a cluster can send the email of a run another server started
 * (CWBA-607): one hidden file per reference in {@link RepositoryShelf#FOLDER}, read and written as the system and
 * sealed with the key in {@code system/pipelines/record.key}. Servers sharing a repository need the same key file; a
 * record without a seal that holds is ignored. A server that still has the file of earlier versions
 * ({@code system/pipelines/failure-email-recipients.json}) moves its entries into the repository at start-up.
 *
 * <p>Only kept while the server sends failure emails: once that is switched off, all are deleted, at the next run or
 * start-up. Otherwise deleted when the end is recorded, and after {@link #KEPT} at the latest. Nothing here can fail a
 * run: without an entry only the administrators get the email.
 */
class ScheduledRunRecipients {
  private static final Log logger = LogFactory.getLog( ScheduledRunRecipients.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  static final Duration KEPT = Duration.ofDays( 30 );
  static final List<String> KEYS = List.of( "_SCH_EMAIL_TO", "_SCH_EMAIL_CC", "_SCH_EMAIL_BCC" );
  private static final Object LOCK = new Object();

  /** Where the entries are kept: all of them, by reference. */
  interface Shelf {
    /** All entries; empty when there are none. */
    ObjectNode read() throws Exception;

    /** Stores {@code after}; {@code before} is what {@link #read} gave, so only the changes need writing. */
    void write( ObjectNode before, ObjectNode after ) throws Exception;
  }

  /** The file of earlier versions, which only this server could read. */
  static final String LEGACY_FILE = "system/pipelines/failure-email-recipients.json";

  private final Shelf shelf;
  /** The file of earlier versions, moved to the shelf at start-up; null for none. */
  private final Shelf legacy;
  private final BooleanSupplier mailIsOn;
  private final Supplier<IScheduler> scheduler;

  ScheduledRunRecipients() {
    this( new RepositoryShelf(),
      new FileShelf( () -> Path.of( PentahoSystem.getApplicationContext().getSolutionPath( LEGACY_FILE ) ) ),
      () -> Boolean.parseBoolean( PentahoSystem.getSystemSetting( "scheduler.failure.email.enabled", "false" ) ),
      () -> PentahoSystem.get( IScheduler.class, "IScheduler2", null ) );
  }

  /** In one file of this server. */
  ScheduledRunRecipients( Supplier<Path> file, BooleanSupplier mailIsOn, Supplier<IScheduler> scheduler ) {
    this( new FileShelf( file ), null, mailIsOn, scheduler );
  }

  ScheduledRunRecipients( Shelf shelf, Shelf legacy, BooleanSupplier mailIsOn, Supplier<IScheduler> scheduler ) {
    this.shelf = shelf;
    this.legacy = legacy;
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

  /**
   * Those past their time, or all when no failure emails are sent any more. Also at start-up, for a server without new
   * runs; then the entries of the file of earlier versions are moved to the shelf first.
   */
  void deleteOld() {
    moveLegacy();
    change( all -> { } );
  }

  private void moveLegacy() {
    if ( legacy == null ) {
      return;
    }
    synchronized ( LOCK ) {
      try {
        ObjectNode old = legacy.read();
        if ( old.isEmpty() ) {
          return;
        }
        ObjectNode before = shelf.read();
        ObjectNode after = before.deepCopy();
        old.properties().forEach( e -> after.set( e.getKey(), e.getValue() ) );
        shelf.write( before, after );
        legacy.write( old, JSON.createObjectNode() );
        logger.info( "Moved " + old.size() + " kept recipient list(s) of failure emails into the repository" );
      } catch ( Exception | LinkageError e ) {
        logger.warn( "Couldn't move the kept recipients of failure emails into the repository; trying again at the next start ("
          + e.getClass().getName() + ")" );
      }
    }
  }

  private ObjectNode read() {
    try {
      return shelf.read();
    } catch ( Exception | LinkageError e ) {
      // not the message: it may quote the text, which holds addresses
      logger.warn( "The kept recipients of failure emails can't be read (" + e.getClass().getName() + ")" );
      return JSON.createObjectNode();
    }
  }

  private boolean change( java.util.function.Consumer<ObjectNode> change ) {
    synchronized ( LOCK ) {
      try {
        ObjectNode before = shelf.read();
        ObjectNode all = before.deepCopy();
        change.accept( all );
        if ( !mailIsOn.getAsBoolean() ) {
          all.removeAll();
        }
        Instant oldest = Instant.now().minus( KEPT );
        all.properties().removeIf( e -> !isAfter( e.getValue().path( "at" ).asText(), oldest ) );
        if ( !all.equals( before ) ) {
          shelf.write( before, all );
        }
        return true;
      } catch ( Exception | LinkageError e ) {
        logger.warn( "Couldn't keep the recipients of a failure email, so only the administrators will get it (" + e.getClass().getName() + ")" );
        return false;
      }
    }
  }

  /** All in one JSON file of this server, readable by its account only. */
  static final class FileShelf implements Shelf {
    private final Supplier<Path> file;

    FileShelf( Supplier<Path> file ) {
      this.file = file;
    }

    @Override
    public ObjectNode read() {
      Path path = file.get();
      try {
        if ( Files.exists( path ) && JSON.readTree( Files.readString( path ) ) instanceof ObjectNode all ) {
          return all;
        }
      } catch ( IOException | RuntimeException e ) {
        // not the message: a JSON error quotes the text, which holds addresses
        logger.warn( "The kept recipients of failure emails can't be read; starting again (" + e.getClass().getName() + ")" );
      }
      return JSON.createObjectNode();
    }

    @Override
    public void write( ObjectNode before, ObjectNode all ) throws IOException {
      Path target = file.get();
      if ( all.isEmpty() ) {
        Files.deleteIfExists( target );
        return;
      }
      Files.createDirectories( target.getParent() );
      Path written = target.resolveSibling( target.getFileName() + ".new" );
      Files.deleteIfExists( written );
      if ( target.getFileSystem().supportedFileAttributeViews().contains( "posix" ) ) {
        Files.createFile( written, PosixFilePermissions.asFileAttribute( PosixFilePermissions.fromString( "rw-------" ) ) );
      }
      Files.writeString( written, all.toString() );
      Files.move( written, target, StandardCopyOption.REPLACE_EXISTING );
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
