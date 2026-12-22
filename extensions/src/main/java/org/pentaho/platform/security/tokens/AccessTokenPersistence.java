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
package org.pentaho.platform.security.tokens;

import java.util.List;

/** Where the {@link AccessTokenStore} keeps its tokens. */
public interface AccessTokenPersistence {

  List<AccessToken> loadAll() throws Exception;

  void save( AccessToken token ) throws Exception;

  void delete( String id ) throws Exception;
}
