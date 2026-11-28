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



package org.pentaho.platform.api.repository2.unified;

import org.pentaho.platform.api.engine.IPentahoSession;

/**
 * Repository voter manager to store list of repository access voters
 * 
 * @author rmansoor
 * 
 */
public interface IRepositoryAccessVoterManager {

  /**
   * Register a new repository access voter to the platform
   * 
   * @param voter
   */
  public void registerVoter( IRepositoryAccessVoter voter );

  /**
   * Evaluate if the current caller has access to the perform given operation on the current repository item
   * 
   * @param file
   * @param operation
   * @param repositoryFileAcl
   * @param session
   * @return
   */
  public boolean hasAccess( final RepositoryFile file, final RepositoryFilePermission operation,
      final RepositoryFileAcl repositoryFileAcl, final IPentahoSession session );

  /**
   * Tells callers whether {@link #hasAccess} would read the <code>repositoryFileAcl</code> argument for this session.
   * Building a {@link RepositoryFileAcl} costs several repository calls, so callers that walk many files (folder trees,
   * listings) can skip it, and pass <code>null</code>, when this returns <code>false</code>.
   * <p>
   * The default is <code>true</code>, which is always safe.
   *
   * @param session the session the access check is made for
   * @return <code>false</code> only when <code>hasAccess</code> is known to ignore the ACL for this session
   */
  default boolean isAclRequired( final IPentahoSession session ) {
    return true;
  }
}
