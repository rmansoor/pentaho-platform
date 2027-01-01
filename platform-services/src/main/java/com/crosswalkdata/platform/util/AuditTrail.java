/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.util;

import com.crosswalkdata.platform.api.audit.IAuditTrail;
import com.crosswalkdata.platform.access.PlatformAccess;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import com.crosswalkdata.platform.api.audit.AuditEvent;
import com.crosswalkdata.platform.api.audit.IAuditLog;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.function.Supplier;

/**
 * Where platform code records to the audit trail (CWBA-1020 b): fills in the signed-in user and the client's address
 * when the caller didn't, and never fails or slows the caller. Recording can be held back for nested calls, so an
 * action is recorded once where its meaning is known (a restore to the home folder is not also a delete).
 */
public final class AuditTrail {

  private static final Log LOG = LogFactory.getLog( AuditTrail.class );
  private static final ThreadLocal<Integer> QUIET = ThreadLocal.withInitial( () -> 0 );

  private AuditTrail() {
  }

  /** Records the event, with the current user and client address where they aren't set. */
  public static void record( AuditEvent.Builder event ) {
    if ( event == null || QUIET.get() > 0 ) {
      return;
    }
    try {
      IAuditLog log = PlatformAccess.get( IAuditLog.class );
      if ( log == null ) {
        return;
      }
      AuditEvent built = event.build();
      if ( built.getActor() == null ) {
        event.actor( currentUser() );
      }
      if ( built.getClientIp() == null ) {
        event.clientIp( clientIp() );
      }
      log.record( event.build() );
    } catch ( RuntimeException | LinkageError e ) {
      LOG.debug( "Could not record an audit event", e );
    }
  }

  /** Runs {@code work} without recording anything it does; returns its result. */
  public static <T> T quietly( Supplier<T> work ) {
    QUIET.set( QUIET.get() + 1 );
    try {
      return work.get();
    } finally {
      QUIET.set( QUIET.get() - 1 );
    }
  }

  /** {@link #quietly(Supplier)} for work that throws checked exceptions. */
  public static <T, E extends Exception> T quietlyChecked( CheckedSupplier<T, E> work ) throws E {
    QUIET.set( QUIET.get() + 1 );
    try {
      return work.get();
    } finally {
      QUIET.set( QUIET.get() - 1 );
    }
  }

  /** Work that may throw. */
  @FunctionalInterface
  public interface CheckedSupplier<T, E extends Exception> {
    T get() throws E;
  }

  /** Whether recording is held back on this thread. */
  public static boolean isQuiet() {
    return QUIET.get() > 0;
  }

  /** The signed-in user's name, or null. */
  public static String currentUser() {
    IPentahoSession session = PlatformAccess.session();
    return session == null ? null : session.getName();
  }

  /** The address of the client of the current HTTP request, or null off a request. */
  public static String clientIp() {
    RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
    if ( attributes instanceof ServletRequestAttributes ) {
      return ( (ServletRequestAttributes) attributes ).getRequest().getRemoteAddr();
    }
    return null;
  }

  /** Whether this thread is serving an HTTP request (and not, say, the server starting up or a schedule). */
  public static boolean onRequest() {
    return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes;
  }

  /** {@link IAuditTrail} for the platform's lookups, registered in pentahoObjects.spring.xml. */
  public static final class Provider implements IAuditTrail {
    @Override
    public void record( AuditEvent.Builder event ) {
      AuditTrail.record( event );
    }

    @Override
    public boolean isQuiet() {
      return AuditTrail.isQuiet();
    }
  }
}
