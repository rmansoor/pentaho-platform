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

import org.pentaho.platform.security.tokens.AccessToken;
import org.pentaho.platform.security.tokens.AccessTokenStore;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.ScopedSignIn;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Signs in desktop and command-line tools with a personal access token sent as the Basic password
 * ({@code <user>:hlx_...}). Published into the platform's authentication-provider slot.
 * <ul>
 *   <li>Passwords without the {@code hlx_} prefix are not looked at (abstain), so ordinary passwords
 *   go to the configured provider as before.</li>
 *   <li>API requests only: the request must carry an {@code Authorization: Basic} header, so a token
 *   typed into the browser sign-in form is not accepted.</li>
 *   <li>The token must belong to the user name sent, must not be expired, and, for an SSO user, the
 *   name must still be bound to the identity provider account the token was made for.</li>
 *   <li>Roles come from the user's current lookup (the federated store for SSO users), so a group
 *   change at the identity provider, or an administrator removing the user, applies to tokens too.</li>
 *   <li>Failed attempts are logged (user and address, never the token) and limited: after
 *   {@link #MAX_FAILURES} failures for one user from one address within {@link #WINDOW}, further
 *   token sign-ins from there are refused until the window has passed.</li>
 *   <li>The result is marked ({@link #DETAIL_TOKEN} in its details), so a token cannot make tokens.</li>
 *   <li>A token made for one scope (CWBA-614) also carries {@link #DETAIL_SCOPES} and the platform's
 *   {@link ScopedSignIn#DETAIL_SCOPE}, so the server refuses it outside that scope's calls.</li>
 * </ul>
 */
public class AccessTokenAuthenticationProvider implements AuthenticationProvider {

  public static final String DETAIL_TOKEN = "helix.sso.token";
  /** In the details of a sign-in with a scoped token: its scopes (a list), as the scheduler's Run now reads them. */
  public static final String DETAIL_SCOPES = "helix.sso.scopes";

  static final int MAX_FAILURES = 10;
  static final Duration WINDOW = Duration.ofMinutes( 15 );

  private static final Log logger = LogFactory.getLog( AccessTokenAuthenticationProvider.class );

  /** The request being signed in: whether it uses Basic authentication, and from where. */
  public interface ApiRequest {
    boolean basic();

    String address();
  }

  private final AccessTokenStore tokens;
  private final Function<String, UserDetails> users;
  private final Function<String, String> bindings;
  private final Supplier<ApiRequest> request;
  private final Clock clock;
  private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();

  public AccessTokenAuthenticationProvider( AccessTokenStore tokens, FederatedUserStore federated ) {
    this( tokens, AccessTokenAuthenticationProvider::platformUser,
      user -> AccessTokensResource.bindingOf( federated, user ),
      AccessTokenAuthenticationProvider::currentRequest, Clock.systemUTC() );
  }

  AccessTokenAuthenticationProvider( AccessTokenStore tokens, Function<String, UserDetails> users,
                                     Function<String, String> bindings, Supplier<ApiRequest> request, Clock clock ) {
    this.tokens = tokens;
    this.users = users;
    this.bindings = bindings;
    this.request = request;
    this.clock = clock;
  }

  @Override
  public Authentication authenticate( Authentication authentication ) throws AuthenticationException {
    Object credentials = authentication.getCredentials();
    if ( !( credentials instanceof String presented ) || !presented.startsWith( AccessTokenStore.PREFIX ) ) {
      return null; // not a token: leave it to the other providers
    }
    ApiRequest api = request.get();
    if ( api == null || !api.basic() ) {
      return null; // the browser form, or no request at all: tokens are for API clients
    }
    String user = authentication.getName();
    String key = user + "|" + api.address();
    if ( blocked( key ) ) {
      throw new LockedException( "Too many failed access token sign-ins; try again later" );
    }
    AccessToken token = tokens.authenticate( user, presented );
    if ( token == null ) {
      throw fail( key, user, api, "unknown, expired or someone else's token" );
    }
    if ( token.getBinding() != null && !token.getBinding().equals( bindings.apply( user ) ) ) {
      throw fail( key, user, api, "token '" + token.getName() + "' was made for another identity provider account" );
    }
    UserDetails details;
    try {
      details = users.apply( user );
    } catch ( UsernameNotFoundException e ) {
      details = null;
    }
    if ( details == null ) {
      throw fail( key, user, api, "the user no longer exists" );
    }
    if ( !details.isEnabled() ) {
      throw new DisabledException( "The access token's user is disabled" );
    }
    failures.remove( key );
    // A fresh principal without the stored (unusable) password.
    User principal = new User( details.getUsername(), "", details.getAuthorities() );
    UsernamePasswordAuthenticationToken result =
      UsernamePasswordAuthenticationToken.authenticated( principal, null, details.getAuthorities() );
    result.setDetails( details( token ) );
    return result;
  }

  static Map<String, Object> details( AccessToken token ) {
    Map<String, Object> details = new java.util.HashMap<>();
    details.put( DETAIL_TOKEN, token.getId() );
    if ( token.isScoped() ) {
      details.put( DETAIL_SCOPES, token.getScopes() );
      // one scope is offered today; a token with several is refused everywhere by the scoped sign-in filter
      details.put( ScopedSignIn.DETAIL_SCOPE, token.getScopes().size() == 1 ? token.getScopes().get( 0 ) : String.join( " ", token.getScopes() ) );
    }
    return Map.copyOf( details );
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

  private BadCredentialsException fail( String key, String user, ApiRequest api, String why ) {
    Deque<Instant> recent = failures.computeIfAbsent( key, k -> new ArrayDeque<>() );
    int count;
    synchronized ( recent ) {
      prune( recent );
      recent.addLast( clock.instant() );
      count = recent.size();
    }
    logger.warn( "Access token sign-in refused for '" + user + "' from " + api.address() + ": " + why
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

  /** True when this sign-in was made with an access token. */
  public static boolean signedInWithToken( Authentication authentication ) {
    return authentication != null && authentication.getDetails() instanceof Map<?, ?> m && m.containsKey( DETAIL_TOKEN );
  }

  private static UserDetails platformUser( String name ) {
    UserDetailsService service = PentahoSystem.get( UserDetailsService.class );
    if ( service == null ) {
      throw new UsernameNotFoundException( "No user-details service" );
    }
    return service.loadUserByUsername( name );
  }

  private static ApiRequest currentRequest() {
    RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
    if ( !( attributes instanceof ServletRequestAttributes servlet ) ) {
      return null;
    }
    HttpServletRequest http = servlet.getRequest();
    String header = http.getHeader( "Authorization" );
    boolean basic = header != null && header.toLowerCase( Locale.ROOT ).startsWith( "basic " );
    String address = http.getRemoteAddr();
    return new ApiRequest() {
      @Override
      public boolean basic() {
        return basic;
      }

      @Override
      public String address() {
        return address;
      }
    };
  }
}
