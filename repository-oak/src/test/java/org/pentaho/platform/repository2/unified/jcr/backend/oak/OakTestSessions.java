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

package org.pentaho.platform.repository2.unified.jcr.backend.oak;

import java.security.PrivilegedExceptionAction;

import javax.jcr.Repository;
import javax.jcr.Session;
import javax.security.auth.Subject;

import org.apache.jackrabbit.oak.spi.security.authentication.SystemSubject;

/** Full-access sessions for tests: Oak's own admin user has no password (CWBA-124). */
public final class OakTestSessions {

  private OakTestSessions() {
  }

  public static Session system( Repository repository ) throws javax.jcr.RepositoryException {
    try {
      return Subject.doAs( SystemSubject.INSTANCE, (PrivilegedExceptionAction<Session>) () -> repository.login( null,
        null ) );
    } catch ( java.security.PrivilegedActionException e ) {
      throw e.getException() instanceof javax.jcr.RepositoryException
        ? (javax.jcr.RepositoryException) e.getException() : new javax.jcr.RepositoryException( e.getException() );
    }
  }
}
