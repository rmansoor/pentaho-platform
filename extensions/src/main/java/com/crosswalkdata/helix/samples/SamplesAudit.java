/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The samples packages' audit log (CWBA-1119): one line per change, in the style of the Plugin Manager's. */
final class SamplesAudit {

  static final String LOGGER = "helix.audit.samples";
  private static final Logger audit = LoggerFactory.getLogger( LOGGER );

  private SamplesAudit() {
  }

  /** {@code action=<import|kept|failed|stopped> package=<id> version=<v> <detail>} */
  static void line( String action, String id, String version, String detail ) {
    audit.info( "action={} package={} version={} {}", clean( action ), clean( id ), clean( version ),
      detail == null ? "" : clean( detail ) );
  }

  /** No line breaks or control characters in a log line. */
  static String clean( String s ) {
    if ( s == null ) {
      return "";
    }
    StringBuilder b = new StringBuilder( s.length() );
    for ( char c : s.toCharArray() ) {
      b.append( Character.isISOControl( c ) ? ' ' : c );
    }
    return b.length() > 500 ? b.substring( 0, 500 ) + "..." : b.toString();
  }
}
