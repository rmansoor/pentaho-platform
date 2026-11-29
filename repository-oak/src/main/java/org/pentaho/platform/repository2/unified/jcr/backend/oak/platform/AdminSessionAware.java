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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.platform;

import java.util.concurrent.Callable;

import javax.jcr.Session;

/**
 * Something that needs repository admin sessions, which only exist once the repository has started: the Oak backend
 * hands it a source of them when it starts (so Spring needs no cycle between the backend and its session support).
 */
public interface AdminSessionAware {
  void setAdminSessions( Callable<Session> adminSessions );
}
