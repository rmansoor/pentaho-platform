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
package org.pentaho.platform.web.http.api.resources.services;

import org.pentaho.di.core.bowl.Bowl;
import org.pentaho.di.repository.Repository;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.repository2.unified.SharedObjectsGeneration;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Clears a PDI bowl's cache of shared objects (CWDI-367), always or only when they may have changed since it was last
 * cleared. Each bowl remembers the {@link SharedObjectsGeneration} of its last clearing, so a change made in one
 * session reaches the bowls of all the others.
 *
 * <p>"May have changed" knows only this server's changes: with several servers on one repository, a change made on
 * another one is seen here once this server clears the bowl for another reason. So only what can live with a slightly
 * old list of shared objects, such as a download, may clear only when changed; a run clears always.</p>
 */
public final class BowlCaches {
  /** Where the PDI repository of each session is kept, by user name. */
  public static final String PDI_REPOSITORY_REGION = "pdi-repository-cache";

  private static final Map<Bowl, Long> CLEARED = Collections.synchronizedMap( new WeakHashMap<>() );

  private BowlCaches() {
  }

  /** Clears the bowl's cache. */
  public static void clear( Bowl bowl ) {
    if ( bowl != null ) {
      // Read first: a change while the cache is cleared counts as not seen yet.
      long now = SharedObjectsGeneration.current();
      bowl.clearCache();
      CLEARED.put( bowl, now );
    }
  }

  /** Clears the bowl's cache if shared objects may have changed since it was last cleared here. True when cleared. */
  public static boolean clearIfChanged( Bowl bowl ) {
    if ( bowl == null ) {
      return false;
    }
    long now = SharedObjectsGeneration.current();
    Long at = CLEARED.get( bowl );
    if ( at != null && at == now ) {
      return false;
    }
    bowl.clearCache();
    CLEARED.put( bowl, now );
    return true;
  }

  /** The bowl of the session's PDI repository, if the session has one. */
  public static Bowl sessionRepositoryBowl( IPentahoSession session ) {
    ICacheManager cacheManager = PentahoSystem.getCacheManager( session );
    if ( cacheManager == null || session == null ) {
      return null;
    }
    Repository repository = (Repository) cacheManager.getFromRegionCache( PDI_REPOSITORY_REGION, session.getName() );
    return repository == null ? null : repository.getBowl();
  }
}
