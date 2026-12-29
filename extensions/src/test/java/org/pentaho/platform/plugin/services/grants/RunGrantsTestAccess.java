/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.grants;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;

/** Tests elsewhere make their own grant service, and look at everything it holds. */
public final class RunGrantsTestAccess {

  private RunGrantsTestAccess() {
  }

  public static RunGrants create( Clock clock, Duration lifetime ) {
    return new RunGrants( clock, lifetime );
  }

  /** Every field of the service and its grants, as text. */
  public static String dump( RunGrants grants ) throws Exception {
    StringBuilder b = new StringBuilder();
    for ( String f : new String[] { "unbound", "bound" } ) {
      Field field = RunGrants.class.getDeclaredField( f );
      field.setAccessible( true );
      java.util.Map<?, ?> m = (java.util.Map<?, ?>) field.get( grants );
      m.forEach( ( k, v ) -> {
        b.append( k ).append( '=' );
        for ( Field gf : RunGrants.Grant.class.getDeclaredFields() ) {
          gf.setAccessible( true );
          try {
            b.append( gf.getName() ).append( ':' ).append( gf.get( v ) ).append( ',' );
          } catch ( IllegalAccessException e ) {
            throw new IllegalStateException( e );
          }
        }
        b.append( '\n' );
      } );
    }
    return b.toString();
  }
}
