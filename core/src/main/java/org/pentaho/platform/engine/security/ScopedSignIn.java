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

package org.pentaho.platform.engine.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Map;

/**
 * A sign-in that may use one part of the API only: the Plugin Manager's script accounts (CWBA-565), which sign in with a
 * Plugin Manager token. Such a sign-in carries its scope in its details; it has only the role every signed-in user has,
 * gets no home folder and is refused outside its API path.
 */
public final class ScopedSignIn {

  /** Key in the sign-in's details (a map) that holds its scope. */
  public static final String DETAIL_SCOPE = "helix.scope";
  /** Key in the sign-in's details that holds the id of the token used. */
  public static final String DETAIL_TOKEN = "helix.scope.token";
  /** Key in the sign-in's details that holds the name of the token used. */
  public static final String DETAIL_TOKEN_NAME = "helix.scope.token-name";

  /** The Plugin Manager's scope. */
  public static final String PLUGIN_MANAGER = "plugin-manager";
  /** The API path a {@link #PLUGIN_MANAGER} sign-in may use, below the web application. */
  public static final String PLUGIN_MANAGER_PATH = "/api/plugin-manager/v1";
  /** How a script account's name starts, so it can never be a user's name. */
  public static final String SCRIPT_ACCOUNT_PREFIX = "script:";

  private ScopedSignIn() {
  }

  /** The sign-in's scope, or null for an ordinary sign-in. */
  public static String scopeOf( Authentication authentication ) {
    if ( authentication != null && authentication.getDetails() instanceof Map<?, ?> details ) {
      Object scope = details.get( DETAIL_SCOPE );
      return scope instanceof String s ? s : null;
    }
    return null;
  }

  /** True when the current request signed in with a scope. */
  public static boolean current( String scope ) {
    return scope != null && scope.equals( scopeOf( SecurityContextHolder.getContext().getAuthentication() ) );
  }

  /** A detail of the current sign-in, or null. */
  public static String currentDetail( String key ) {
    Authentication a = SecurityContextHolder.getContext().getAuthentication();
    if ( a != null && a.getDetails() instanceof Map<?, ?> details && details.get( key ) instanceof String s ) {
      return s;
    }
    return null;
  }

  /**
   * True when a path below the web application (servlet path plus path info) is one the scope may use. Paths with
   * {@code ..} or {@code ;} are never in scope.
   */
  public static boolean allows( String scope, String path ) {
    if ( !PLUGIN_MANAGER.equals( scope ) || path == null || path.contains( ".." ) || path.contains( ";" )
      || path.contains( "//" ) ) {
      return false;
    }
    return path.equals( PLUGIN_MANAGER_PATH ) || path.startsWith( PLUGIN_MANAGER_PATH + "/" );
  }
}
