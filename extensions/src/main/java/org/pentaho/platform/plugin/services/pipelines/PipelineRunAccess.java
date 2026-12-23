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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.AuditException;
import org.pentaho.platform.api.engine.IAuditEntry;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.pipelines.IPipelineRunLogAccess;
import org.pentaho.platform.api.pipelines.PipelineRun;
import org.pentaho.platform.engine.core.audit.MessageTypes;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Whose runs somebody may see, stop and read the log of (CWDI-326): their own, and administrators all. */
public class PipelineRunAccess implements IPipelineRunLogAccess {
  private static final Log logger = LogFactory.getLog( PipelineRunAccess.class );
  static final String OBJECT_TYPE = "pipeline run log";

  /** The audit record of one read; throws when it wasn't written. */
  interface Audit {
    void read( PipelineRun run, String reader ) throws Exception;
  }

  private final Supplier<String> user;
  private final BooleanSupplier administrator;
  private final Audit audit;

  public PipelineRunAccess() {
    this( () -> {
      IPentahoSession session = PentahoSessionHolder.getSession();
      return session == null || !session.isAuthenticated() ? null : session.getName();
    }, () -> {
      IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
      return policy != null && policy.isAllowed( AdministerSecurityAction.NAME );
    }, PipelineRunAccess::write );
  }

  PipelineRunAccess( Supplier<String> user, BooleanSupplier administrator, Audit audit ) {
    this.user = user;
    this.administrator = administrator;
    this.audit = audit;
  }

  public boolean isAdministrator() {
    return isSignedIn() && administrator.getAsBoolean();
  }

  private boolean isSignedIn() {
    String name = user.get();
    return name != null && !name.isEmpty();
  }

  /** Whether the run is the current user's, or the user is an administrator. */
  public boolean mayUse( PipelineRun run ) {
    return isSignedIn() && ( user.get().equals( run.user() ) || administrator.getAsBoolean() );
  }

  /**
   * Writes the record with the server's audit writer itself: AuditHelper would swallow a failure. An administrator who
   * chose not to audit (NullAuditEntry) is respected; with no writer at all, nothing can be recorded, so nothing is read.
   */
  static void write( PipelineRun run, String reader ) throws AuditException {
    IAuditEntry entry = PentahoSystem.get( IAuditEntry.class, null );
    if ( entry == null ) {
      throw new AuditException( "No audit writer is set up" );
    }
    entry.auditAll( run.id(), run.id(), run.path() == null ? OBJECT_TYPE : run.path(), OBJECT_TYPE, reader, MessageTypes.EXECUTION,
      "read", run.user(), null, 0 );
  }

  /** True only once the read's audit record is written, so a log is never given without one. */
  @Override
  public boolean openLog( PipelineRun run ) {
    if ( !mayUse( run ) ) {
      logger.warn( "The log of run " + run.id() + " was refused to " + user.get() );
      return false;
    }
    try {
      audit.read( run, user.get() );
      return true;
    } catch ( Exception e ) {
      logger.error( "The log of run " + run.id() + " isn't given to " + user.get() + ": its audit record couldn't be written", e );
      return false;
    }
  }
}
