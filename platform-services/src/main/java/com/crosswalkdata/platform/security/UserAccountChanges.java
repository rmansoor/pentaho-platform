/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security;

import org.pentaho.platform.api.engine.security.userroledao.IUserAccountChanges;
import com.crosswalkdata.platform.access.PlatformAccess;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener;
import org.pentaho.platform.api.engine.security.userroledao.UserCaches;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.AccountChange;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.Change;
import com.crosswalkdata.platform.security.SystemSessions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.OptionalLong;

/**
 * Tells the published {@link IUserAccountListener}s about a change to a user's account (CWBA-836). Called after the
 * change is saved: by the user and role store's proxy for passwords, roles and users, and by the single sign-on plugin
 * when an administrator removes an SSO user. Nothing here can block or undo the change.
 */
public final class UserAccountChanges {
  private static final Log LOG = LogFactory.getLog( UserAccountChanges.class );

  private UserAccountChanges() {
  }

  /** The file, in the solution's system folder, that holds the count of account changes. */
  public static final String COUNT_FILE = ".helix-account-changes";

  private static final Object COUNT_LOCK = new Object();
  /** The highest number handed out by this server; the file is never set lower. */
  private static long last;
  /** Where the count is kept; null means the solution's system folder. For tests. */
  private static volatile Path countFile;

  /** A change to {@code user}'s account, made by whoever is acting on this thread now. */
  public static void changed( String user, Change change ) {
    if ( user == null || user.isEmpty() ) {
      return;
    }
    // the server's caches of the user first, whatever happens below (fire does it again for its other callers)
    UserCaches.forget( user );
    // counted and saved first, so a number a listener keeps is never higher than the saved count
    long number = next();
    fire( new AccountChange( user, change, SystemSessions.actor( PlatformAccess.session() ), number ) );
  }

  /**
   * How many account changes this server has counted (CWBA-836), for a plugin to tell on start whether it missed some
   * while it wasn't running: compare with the highest {@link AccountChange#getNumber()} it heard. Empty when the server
   * has never counted one. Throws when the count can't be read: treat that as "may have missed changes".
   */
  public static OptionalLong count() throws IOException {
    synchronized ( COUNT_LOCK ) {
      Path f = countPath();
      if ( !Files.exists( f ) ) {
        return last > 0 ? OptionalLong.of( last ) : OptionalLong.empty();
      }
      return OptionalLong.of( Math.max( last, read( f ) ) );
    }
  }

  /** The next number, saved before it is used; 0 when it can't be saved (the change is still passed on). */
  static long next() {
    synchronized ( COUNT_LOCK ) {
      try {
        Path f = countPath();
        long onFile = Files.exists( f ) ? read( f ) : 0;
        long n = Math.max( last, onFile ) + 1;
        write( f, n );
        last = n;
        return n;
      } catch ( IOException | RuntimeException e ) {
        // a plugin that later can't read a sensible count re-checks what it holds, so this fails safe
        LOG.warn( "The count of account changes couldn't be saved: " + e.getClass().getSimpleName() );
        return 0;
      }
    }
  }

  private static long read( Path f ) throws IOException {
    String text = Files.readString( f, StandardCharsets.US_ASCII ).trim();
    try {
      long n = Long.parseLong( text );
      if ( n < 0 ) {
        throw new IOException( COUNT_FILE + " holds a negative count" );
      }
      return n;
    } catch ( NumberFormatException e ) {
      throw new IOException( COUNT_FILE + " doesn't hold a count", e );
    }
  }

  /** Whole or not at all: a temporary file renamed over the old one. */
  private static void write( Path f, long n ) throws IOException {
    Files.createDirectories( f.getParent() );
    Path tmp = Files.createTempFile( f.getParent(), COUNT_FILE, ".tmp" );
    try {
      Files.writeString( tmp, Long.toString( n ) + "\n", StandardCharsets.US_ASCII );
      try {
        Files.move( tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
      } catch ( AtomicMoveNotSupportedException e ) {
        Files.move( tmp, f, StandardCopyOption.REPLACE_EXISTING );
      }
    } finally {
      Files.deleteIfExists( tmp );
    }
  }

  private static Path countPath() {
    Path f = countFile;
    if ( f != null ) {
      return f;
    }
    return Paths.get( PlatformAccess.applicationContext().getSolutionPath( "system" ) ).resolve( COUNT_FILE );
  }

  /**
   * For tests only: keep the count in {@code f} (null: the solution's system folder again), starting from what is
   * there, so a test never writes into a real solution.
   */
  public static void useCountFile( Path f ) {
    synchronized ( COUNT_LOCK ) {
      countFile = f;
      last = 0;
    }
  }

  /**
   * Calls every published listener; one that fails is logged and the rest still hear about it. First the server's
   * caches of the user ({@link UserCaches}) drop what they hold, so the listeners and the user's next request see the
   * account as it is now.
   */
  public static void fire( AccountChange change ) {
    UserCaches.forget( change.getUser() );
    List<IUserAccountListener> listeners;
    try {
      listeners = PlatformAccess.getAll( IUserAccountListener.class, null );
    } catch ( RuntimeException e ) {
      LOG.warn( "Account changes can't be passed on (" + change.getChange() + " for " + change.getUser() + "): "
        + e.getClass().getSimpleName() );
      return;
    }
    if ( listeners == null ) {
      return;
    }
    for ( IUserAccountListener l : listeners ) {
      try {
        l.accountChanged( change );
      } catch ( RuntimeException | LinkageError e ) {
        LOG.warn( "An account-change listener (" + l.getClass().getName() + ") failed for user " + change.getUser()
          + ", change " + change.getChange() + ": " + e.getClass().getSimpleName() + ". The change stands." );
      }
    }
  }

  /** {@link IUserAccountChanges} for the platform's lookups, registered in pentahoObjects.spring.xml. */
  public static final class Provider implements IUserAccountChanges {
    @Override
    public OptionalLong count() throws IOException {
      return UserAccountChanges.count();
    }
  }
}
