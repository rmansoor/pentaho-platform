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


package org.pentaho.platform.tray;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Says whether something counts as new: the first time, and again once a while has passed. For an audit line of what a
 * page asks for every few seconds.
 */
final class OncePer {

  private final Duration time;
  private final Clock clock;
  /** Oldest first. Forgetting one early only means an extra line. */
  private final Map<Object, Instant> seen = new LinkedHashMap<>();
  private final int max;

  OncePer( Duration time, Clock clock, int max ) {
    this.time = time;
    this.clock = clock;
    this.max = max;
  }

  synchronized boolean isNew( Object what ) {
    Instant now = clock.instant();
    Instant last = seen.get( what );
    if ( last != null && !now.isBefore( last ) && now.isBefore( last.plus( time ) ) ) {
      return false;
    }
    seen.remove( what );
    seen.put( what, now );
    if ( seen.size() > max ) {
      Iterator<Object> oldest = seen.keySet().iterator();
      oldest.next();
      oldest.remove();
    }
    return true;
  }
}
