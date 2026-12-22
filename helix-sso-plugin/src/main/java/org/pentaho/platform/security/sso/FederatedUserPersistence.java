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
package org.pentaho.platform.security.sso;

import java.util.List;

/** Where the {@link FederatedUserStore} keeps its users. */
public interface FederatedUserPersistence {

  List<FederatedUser> loadAll() throws Exception;

  /**
   * The user of exactly this name, or null (CWBA-607: a user who signed in on another server a moment ago). Override
   * when one user can be read without reading them all.
   */
  default FederatedUser load( String name ) throws Exception {
    for ( FederatedUser user : loadAll() ) {
      if ( user.getName().equals( name ) ) {
        return user;
      }
    }
    return null;
  }

  void save( FederatedUser user ) throws Exception;

  void delete( String name ) throws Exception;
}
