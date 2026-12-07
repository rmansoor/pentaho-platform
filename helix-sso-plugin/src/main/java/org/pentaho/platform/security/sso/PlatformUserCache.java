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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.security.core.userdetails.UserCache;

/**
 * Evicts a user from the platform's user cache (published by the platform as {@link UserCache}).
 * <p>
 * The platform's caching user-details service remembers lookups, including "not found". When SSO
 * adds or changes a federated user, an earlier miss (e.g. the local-account check at first sign-in)
 * or stale roles would otherwise hold until the entry expires, and the repository would refuse the
 * user's workspace.
 */
public final class PlatformUserCache {

  private static final Log logger = LogFactory.getLog( PlatformUserCache.class );

  private PlatformUserCache() {
  }

  public static void evict( String userName ) {
    try {
      UserCache cache = PentahoSystem.get( UserCache.class );
      if ( cache != null && userName != null ) {
        cache.removeUserFromCache( userName );
      }
    } catch ( RuntimeException e ) {
      logger.warn( "Could not evict '" + userName + "' from the platform user cache", e );
    }
  }
}
