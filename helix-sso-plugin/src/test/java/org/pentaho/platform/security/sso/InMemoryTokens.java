/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import com.crosswalkdata.platform.security.tokens.AccessToken;
import com.crosswalkdata.platform.security.tokens.AccessTokenPersistence;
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
