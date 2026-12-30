/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security;

import org.pentaho.platform.api.engine.security.IScopedSignIn;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Map;

/**
 * A sign-in that may use one part of the API only. Such a sign-in carries its scope in its details and is refused
 * outside the scope's addresses.
 * <ul>
 *   <li>{@link #PLUGIN_MANAGER}: the Plugin Manager's script accounts (CWBA-565), which sign in with a Plugin Manager
 *   token. They have only the role every signed-in user has and get no home folder.</li>
 *   <li>{@link #SCHEDULER_RUN_NOW}: a person's access token made for an external scheduler (CWBA-614). It may run a
 *   schedule now and list the person's own schedules, nothing else.</li>
 * </ul>
 */
public final class ScopedSignIn {

  /** Key in the sign-in's details (a map) that holds its scope. */
  public static final String DETAIL_SCOPE = "helix.scope";
  /** Key in the sign-in's details that holds the id of the token used. */
  public static final String DETAIL_TOKEN = "helix.scope.token";
  /** Key in the sign-in's details that holds the name of the token used. */
  public static final String DETAIL_TOKEN_NAME = "helix.scope.token-name";

  /** The Plugin Manager's scope. */
  public static final String PLUGIN_MANAGER = IScopedSignIn.PLUGIN_MANAGER;
  /** The API path a {@link #PLUGIN_MANAGER} sign-in may use, below the web application. */
  public static final String PLUGIN_MANAGER_PATH = "/api/plugin-manager/v1";
  /** The scope of an access token that may only run schedules now and list its user's own schedules. */
  public static final String SCHEDULER_RUN_NOW = "scheduler:run-now";
  /** The addresses a {@link #SCHEDULER_RUN_NOW} sign-in may use, below the web application: method and path. */
  public static final java.util.Set<String> SCHEDULER_RUN_NOW_CALLS = java.util.Set.of(
    "POST /api/scheduler/jobs/run-now",
    "GET /api/scheduler/getJobs",
    "GET /api/scheduler/jobs" );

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
   * True when a path below the web application (servlet path plus path info) is one the scope may use, whatever the
   * method. Paths with {@code ..} or {@code ;} are never in scope.
   */
  public static boolean allows( String scope, String path ) {
    if ( !PLUGIN_MANAGER.equals( scope ) || path == null || path.contains( ".." ) || path.contains( ";" )
      || path.contains( "//" ) ) {
      return false;
    }
    return path.equals( PLUGIN_MANAGER_PATH ) || path.startsWith( PLUGIN_MANAGER_PATH + "/" );
  }

  /** True when a request (its HTTP method, and its path below the web application) is one the scope may make. */
  public static boolean allows( String scope, String method, String path ) {
    if ( SCHEDULER_RUN_NOW.equals( scope ) ) {
      return method != null && path != null && SCHEDULER_RUN_NOW_CALLS.contains( method + " " + path );
    }
    return allows( scope, path );
  }

  /** True when the scope is one this server knows. */
  public static boolean known( String scope ) {
    return PLUGIN_MANAGER.equals( scope ) || SCHEDULER_RUN_NOW.equals( scope );
  }

  /** {@link IScopedSignIn} for the platform's lookups, registered in pentahoObjects.spring.xml. */
  public static final class Provider implements IScopedSignIn {
    @Override
    public String scopeOf( Authentication authentication ) {
      return ScopedSignIn.scopeOf( authentication );
    }
  }
}
