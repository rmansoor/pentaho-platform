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

import org.pentaho.platform.security.tokens.AccessToken;
import org.pentaho.platform.security.tokens.AccessTokenPersistence;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Test persistence for tokens: a map; saves counted. */
class InMemoryTokens implements AccessTokenPersistence {
  final Map<String, AccessToken> saved = new LinkedHashMap<>();
  int saves;

  @Override
  public List<AccessToken> loadAll() {
    return new ArrayList<>( saved.values() );
  }

  @Override
  public void save( AccessToken token ) {
    saves++;
    saved.put( token.getId(), token );
  }

  @Override
  public void delete( String id ) {
    saved.remove( id );
  }
}
