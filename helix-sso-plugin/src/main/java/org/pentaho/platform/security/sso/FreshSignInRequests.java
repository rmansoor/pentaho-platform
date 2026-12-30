/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;

import java.io.IOException;
import java.time.Clock;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * CWBA-836: a fresh sign-in at the identity provider, for a sensitive action that needs proof the person is at the
 * keyboard now (approving that sites may show dashboards as them).
 * <p>
 * {@code /oauth2/authorization/<id>?reauth=1} sends the browser to the provider with {@code prompt=login} and
 * {@code max_age=0}, so the provider asks for the person's credentials again instead of reusing its own session, and
 * sets the ID token's {@code auth_time} to now. The sign-in that comes back records that time
 * ({@link HelixOidcLoginFilter#DETAIL_AUTH_TIME}); the plugin that asked checks it is recent, so a provider that
 * ignores the request is caught there.
 * <p>
 * {@code &return=<path>} brings the browser back afterwards: a path on this server only (under the web application's
 * own context path, no scheme, host or backslash), remembered in the session for 10 minutes. Anything else is ignored
 * and the browser goes where a sign-in normally goes.
 */
public final class FreshSignInRequests {

  /** Where sign-ins start, as Spring's redirect filter has it: {@code /oauth2/authorization/<id>}. */
  static final String START = "/oauth2/authorization";
  static final String REAUTH = "reauth";
  static final String RETURN = "return";
  /** Session attribute: {@code <expires ms>|<path>}. */
  static final String RETURN_ATTRIBUTE = "helix.sso.reauth.return";
  static final long RETURN_MS = 10 * 60_000L;
  static final int MAX_RETURN = 2000;
  private static final Pattern SAFE_PATH = Pattern.compile( "/[A-Za-z0-9\\-._~!$&'()*+,;=:@%/?#]*" );

  private FreshSignInRequests() {
  }

  /**
   * The path to come back to, when it is one of this server's own: under {@code contextPath}, starting with a single
   * slash, no backslash or control character. Null otherwise.
   */
  static String safeReturn( String path, String contextPath ) {
    if ( path == null || path.isEmpty() || path.length() > MAX_RETURN || path.startsWith( "//" ) || path.indexOf( '\\' ) >= 0
      || !SAFE_PATH.matcher( path ).matches() ) {
      return null;
    }
    String base = contextPath == null ? "" : contextPath;
    return path.equals( base ) || path.startsWith( base + "/" ) ? path : null;
  }

  /** Spring's resolver, asking the provider for a fresh sign-in when the request says {@code reauth=1}. */
  public static final class Resolver implements OAuth2AuthorizationRequestResolver {
    private final OAuth2AuthorizationRequestResolver delegate;
    private final Clock clock;

    public Resolver( ClientRegistrationRepository registrations, SsoSettings settings ) {
      this( withPkce( new DefaultOAuth2AuthorizationRequestResolver( registrations, START ), settings ), Clock.systemUTC() );
    }

    /**
     * CWBA-953: every sign-in sends a PKCE challenge (S256) and keeps its verifier for the code exchange, also for a
     * client with a secret or key, unless the registration says {@code pkce=false}. Spring adds it on its own only for
     * a public client.
     */
    static DefaultOAuth2AuthorizationRequestResolver withPkce( DefaultOAuth2AuthorizationRequestResolver resolver,
                                                                SsoSettings settings ) {
      Consumer<OAuth2AuthorizationRequest.Builder> pkce = OAuth2AuthorizationRequestCustomizers.withPkce();
      resolver.setAuthorizationRequestCustomizer( builder -> {
        String[] id = new String[ 1 ];
        builder.attributes( a -> id[ 0 ] = (String) a.get( OAuth2ParameterNames.REGISTRATION_ID ) );
        SsoSettings.Registration r = id[ 0 ] == null ? null : settings.registration( id[ 0 ] );
        if ( r == null || r.pkce ) {
          pkce.accept( builder );
        }
      } );
      return resolver;
    }

    Resolver( OAuth2AuthorizationRequestResolver delegate, Clock clock ) {
      this.delegate = delegate;
      this.clock = clock;
    }

    @Override
    public OAuth2AuthorizationRequest resolve( HttpServletRequest request ) {
      return fresh( request, delegate.resolve( request ) );
    }

    @Override
    public OAuth2AuthorizationRequest resolve( HttpServletRequest request, String clientRegistrationId ) {
      return fresh( request, delegate.resolve( request, clientRegistrationId ) );
    }

    private OAuth2AuthorizationRequest fresh( HttpServletRequest request, OAuth2AuthorizationRequest r ) {
      if ( r == null || !"1".equals( request.getParameter( REAUTH ) ) ) {
        return r;
      }
      String back = safeReturn( request.getParameter( RETURN ), request.getContextPath() );
      HttpSession session = request.getSession( back != null );
      if ( session != null ) {
        if ( back != null ) {
          session.setAttribute( RETURN_ATTRIBUTE, ( clock.millis() + RETURN_MS ) + "|" + back );
        } else {
          session.removeAttribute( RETURN_ATTRIBUTE );
        }
      }
      return OAuth2AuthorizationRequest.from( r ).additionalParameters( p -> {
        p.put( "prompt", "login" );
        p.put( "max_age", "0" );
      } ).build();
    }
  }

  /**
   * After a sign-in: back to the remembered path of a fresh sign-in, when there is one and it hasn't expired;
   * otherwise where a sign-in normally goes. The remembered path is used once.
   */
  public static final class SuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {
    private final Clock clock;

    public SuccessHandler() {
      this( Clock.systemUTC() );
    }

    SuccessHandler( Clock clock ) {
      this.clock = clock;
    }

    @Override
    public void onAuthenticationSuccess( HttpServletRequest request, HttpServletResponse response, Authentication authentication )
      throws IOException, jakarta.servlet.ServletException {
      String back = remembered( request );
      if ( back != null ) {
        clearAuthenticationAttributes( request );
        getRedirectStrategy().sendRedirect( request, response, back.substring( request.getContextPath().length() ) );
        return;
      }
      super.onAuthenticationSuccess( request, response, authentication );
    }

    private String remembered( HttpServletRequest request ) {
      HttpSession session = request.getSession( false );
      if ( session == null ) {
        return null;
      }
      Object v = session.getAttribute( RETURN_ATTRIBUTE );
      session.removeAttribute( RETURN_ATTRIBUTE );
      if ( !( v instanceof String s ) || s.indexOf( '|' ) < 0 ) {
        return null;
      }
      long expires;
      try {
        expires = Long.parseLong( s.substring( 0, s.indexOf( '|' ) ) );
      } catch ( NumberFormatException e ) {
        return null;
      }
      String path = s.substring( s.indexOf( '|' ) + 1 );
      return expires > clock.millis() ? safeReturn( path, request.getContextPath() ) : null;
    }
  }
}
