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

package org.pentaho.platform.web.http.security;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.engine.security.ScopedSignIn;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginManagerTokens;
import org.pentaho.platform.security.tokens.AccessToken;
import org.pentaho.platform.security.tokens.AccessTokenStore;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Signs in scripts that use the Plugin Manager's API with a Plugin Manager token (CWBA-565), sent as the Basic password
 * ({@code <account>:hpm_...}). In the authentication manager before the user store, so such a password is never tried
 * as a user's password.
 * <ul>
 *   <li>Passwords without the {@code hpm_} prefix are not looked at (abstain).</li>
 *   <li>Only on Basic requests to the Plugin Manager's API; anywhere else it abstains, so the token is just a wrong
 *   password there.</li>
 *   <li>The sign-in is named {@code script:<account>}, which no user can have. Its only role is the one every signed-in
 *   user has (so the API's "Authenticated" rule lets it through; Manage Plugins comes from its scope), and it carries the scope
 *   {@link ScopedSignIn#PLUGIN_MANAGER} and the token's id and name in its details. {@link ScopedSignInFilter} refuses it
 *   anywhere outside that API.</li>
 *   <li>Failures are logged (account and address, never the token) and limited: after {@link #MAX_FAILURES} for one
 *   account from one address within {@link #WINDOW}, token sign-ins from there are refused until the window passes.</li>
 * </ul>
 */
public class PluginManagerTokenAuthenticationProvider implements AuthenticationProvider {

  static final int MAX_FAILURES = 10;
  static final Duration WINDOW = Duration.ofMinutes( 15 );

  private static final Log logger = LogFactory.getLog( PluginManagerTokenAuthenticationProvider.class );

  /** The request being signed in. */
  public record ApiRequest( boolean basic, String path, String address ) {
  }

  private final Supplier<AccessTokenStore> tokens;
  private final String authenticatedRole;
  private final Supplier<ApiRequest> request;
  private final Clock clock;
  private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();

  /** @param authenticatedRole the role every signed-in user has ({@code singleTenantAuthenticatedAuthorityName}) */
  public PluginManagerTokenAuthenticationProvider( String authenticatedRole ) {
    this( PluginManagerTokens::store, authenticatedRole, PluginManagerTokenAuthenticationProvider::currentRequest,
      Clock.systemUTC() );
  }

  PluginManagerTokenAuthenticationProvider( Supplier<AccessTokenStore> tokens, String authenticatedRole,
                                            Supplier<ApiRequest> request, Clock clock ) {
    this.tokens = tokens;
    this.authenticatedRole = authenticatedRole;
    this.request = request;
    this.clock = clock;
  }

  @Override
  public Authentication authenticate( Authentication authentication ) throws AuthenticationException {
    Object credentials = authentication.getCredentials();
    if ( !( credentials instanceof String presented ) || !presented.startsWith( PluginManagerTokens.PREFIX ) ) {
      return null;
    }
    ApiRequest api = request.get();
    if ( api == null || !api.basic() || !ScopedSignIn.allows( ScopedSignIn.PLUGIN_MANAGER, api.path() ) ) {
      return null;
    }
    String account = authentication.getName();
    if ( account == null || !PluginManagerTokens.ACCOUNT.matcher( account ).matches() ) {
      throw new BadCredentialsException( "Bad credentials" );
    }
    String key = account + "|" + api.address();
    if ( blocked( key ) ) {
      throw new LockedException( "Too many failed Plugin Manager token sign-ins; try again later" );
    }
    AccessToken token = tokens.get().authenticate( account, presented );
    if ( token == null ) {
      throw fail( key, account, api );
    }
    failures.remove( key );
    String name = ScopedSignIn.SCRIPT_ACCOUNT_PREFIX + account;
    UsernamePasswordAuthenticationToken result = UsernamePasswordAuthenticationToken.authenticated( name, null,
      List.of( new SimpleGrantedAuthority( authenticatedRole ) ) );
    result.setDetails( Map.of( ScopedSignIn.DETAIL_SCOPE, ScopedSignIn.PLUGIN_MANAGER,
      ScopedSignIn.DETAIL_TOKEN, token.getId(),
      ScopedSignIn.DETAIL_TOKEN_NAME, token.getName() == null ? "" : token.getName() ) );
    return result;
  }

  private boolean blocked( String key ) {
    Deque<Instant> recent = failures.get( key );
    if ( recent == null ) {
      return false;
    }
    synchronized ( recent ) {
      prune( recent );
      return recent.size() >= MAX_FAILURES;
    }
  }

  private BadCredentialsException fail( String key, String account, ApiRequest api ) {
    Deque<Instant> recent = failures.computeIfAbsent( key, k -> new ArrayDeque<>() );
    int count;
    synchronized ( recent ) {
      prune( recent );
      recent.addLast( clock.instant() );
      count = recent.size();
    }
    // forget windows that have passed, so the map doesn't grow
    for ( Entry<String, Deque<Instant>> e : failures.entrySet() ) {
      synchronized ( e.getValue() ) {
        prune( e.getValue() );
        if ( e.getValue().isEmpty() ) {
          failures.remove( e.getKey(), e.getValue() );
        }
      }
    }
    logger.warn( "Plugin Manager token sign-in refused for script account '" + account + "' from " + api.address()
      + ": unknown, expired or another account's token"
      + ( count >= MAX_FAILURES ? " (further attempts blocked for " + WINDOW.toMinutes() + " minutes)" : "" ) );
    return new BadCredentialsException( "Bad credentials" );
  }

  private void prune( Deque<Instant> recent ) {
    Instant cutoff = clock.instant().minus( WINDOW );
    while ( !recent.isEmpty() && recent.peekFirst().isBefore( cutoff ) ) {
      recent.removeFirst();
    }
  }

  @Override
  public boolean supports( Class<?> authentication ) {
    return UsernamePasswordAuthenticationToken.class.isAssignableFrom( authentication );
  }

  private static ApiRequest currentRequest() {
    RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
    if ( !( attributes instanceof ServletRequestAttributes servlet ) ) {
      return null;
    }
    HttpServletRequest http = servlet.getRequest();
    String header = http.getHeader( "Authorization" );
    boolean basic = header != null && header.toLowerCase( Locale.ROOT ).startsWith( "basic " );
    return new ApiRequest( basic, ScopedSignInFilter.pathOf( http ), http.getRemoteAddr() );
  }
}
