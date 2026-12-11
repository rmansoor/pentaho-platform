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
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Reads a claim by the name an administrator configured. A name is first looked up as it is, so
 * namespaced claims work ({@code cognito:groups}, Auth0's {@code https://example.com/groups}); when
 * there is no such claim, a name with dots is followed into nested objects, as Keycloak puts realm
 * roles in {@code realm_access.roles}.
 */
final class Claims {

  private Claims() {
  }

  static Object value( Map<String, Object> claims, String name ) {
    if ( claims == null || name == null ) {
      return null;
    }
    if ( claims.containsKey( name ) ) {
      return claims.get( name );
    }
    if ( !name.contains( "." ) ) {
      return null;
    }
    Object current = claims;
    for ( String part : name.split( "\\." ) ) {
      if ( !( current instanceof Map<?, ?> map ) ) {
        return null;
      }
      current = map.get( part );
    }
    return current;
  }

  /** The claim as text: a string, or a number or boolean written out; null for anything else. */
  static String string( Map<String, Object> claims, String name ) {
    Object value = value( claims, name );
    if ( value instanceof String || value instanceof Number || value instanceof Boolean ) {
      return String.valueOf( value );
    }
    return null;
  }

  /** The claim as a list of strings: a JSON array, or a single string as a one-element list. */
  static List<String> strings( Map<String, Object> claims, String name ) {
    Object value = value( claims, name );
    if ( value instanceof Collection<?> c ) {
      List<String> out = new ArrayList<>();
      for ( Object o : c ) {
        if ( o != null ) {
          out.add( String.valueOf( o ) );
        }
      }
      return out;
    }
    if ( value instanceof String s ) {
      return List.of( s );
    }
    return List.of();
  }

  /** True only for {@code true} or {@code "true"} (Cognito sends booleans as strings). */
  static boolean isTrue( Map<String, Object> claims, String name ) {
    Object value = value( claims, name );
    return Boolean.TRUE.equals( value ) || "true".equalsIgnoreCase( String.valueOf( value ) );
  }
}
