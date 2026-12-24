/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */
package org.pentaho.platform.security.tokens;

import java.util.List;

/** Where the {@link AccessTokenStore} keeps its tokens. */
public interface AccessTokenPersistence {

  List<AccessToken> loadAll() throws Exception;

  void save( AccessToken token ) throws Exception;

  void delete( String id ) throws Exception;
}
