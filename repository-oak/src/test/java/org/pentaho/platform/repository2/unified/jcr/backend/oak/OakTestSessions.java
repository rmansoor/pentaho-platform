/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
