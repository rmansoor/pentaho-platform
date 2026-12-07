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

  void save( FederatedUser user ) throws Exception;

  void delete( String name ) throws Exception;
}
