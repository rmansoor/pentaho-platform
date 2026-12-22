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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Test persistence: a map, optionally failing like a repository that is not ready yet. */
class InMemoryPersistence implements FederatedUserPersistence {

  final Map<String, FederatedUser> saved = new LinkedHashMap<>();
  boolean down;
  int loads;
  int lookups;

  @Override
  public List<FederatedUser> loadAll() {
    loads++;
    if ( down ) {
      throw new IllegalStateException( "repository not ready" );
    }
    return new ArrayList<>( saved.values() );
  }

  @Override
  public FederatedUser load( String name ) {
    lookups++;
    if ( down ) {
      throw new IllegalStateException( "repository not ready" );
    }
    return saved.get( name );
  }

  @Override
  public void save( FederatedUser user ) {
    if ( down ) {
      throw new IllegalStateException( "repository not ready" );
    }
    saved.put( user.getName(), user );
  }

  @Override
  public void delete( String name ) {
    saved.remove( name );
  }
}
