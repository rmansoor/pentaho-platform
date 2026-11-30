/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Principal;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import javax.jcr.Credentials;
import javax.jcr.SimpleCredentials;
import javax.security.auth.login.FailedLoginException;
import javax.security.auth.login.LoginException;

import org.apache.jackrabbit.oak.spi.security.authentication.AbstractLoginModule;
import org.apache.jackrabbit.oak.spi.security.authentication.AuthInfoImpl;

/**
 * The Oak login for Pentaho's sessions (CWBA-121), as SpringSecurityLoginModule did on Jackrabbit 2: Pentaho has
 * already authenticated the user, and logs into the repository with {@code SimpleCredentials(tenantedUser, ...)}
 * carrying a pre-authentication token (PentahoSessionCredentialsStrategy, ConstantCredentialsStrategy). The token must
 * be one of the configured ones; the password is not checked. The session gets the user's principals (user, roles,
 * everyone) from the {@link PentahoPrincipalProvider}; the admin id gets the repository admin principal.
 * <p>
 * Options (set by {@link PentahoAuthenticationConfiguration}): {@value #OPTION_TOKENS} (a collection of accepted
 * tokens), {@value #OPTION_TOKEN_ATTRIBUTE} and {@value #OPTION_PRINCIPALS} (the provider).
 */
public class PentahoPreAuthLoginModule extends AbstractLoginModule {

  public static final String OPTION_TOKENS = "pentaho.preAuthenticationTokens";

  public static final String OPTION_TOKEN_ATTRIBUTE = "pentaho.tokenAttribute";

  public static final String OPTION_PRINCIPALS = "pentaho.principalProvider";

  /** Optional: the platform's session support, asked for the session's magic ACEs once logged in (CWBA-124). */
  public static final String OPTION_SESSION_SUPPORT = "pentaho.sessionSupport";

  private String userId;

  private Set<Principal> principals;

  @Override
  protected Set<Class> getSupportedCredentials() {
    return Collections.singleton( SimpleCredentials.class );
  }

  @Override
  public boolean login() throws LoginException {
    Credentials credentials = getCredentials();
    if ( !( credentials instanceof SimpleCredentials ) ) {
      return false;
    }
    SimpleCredentials simple = (SimpleCredentials) credentials;
    Object token = simple.getAttribute( (String) options.get( OPTION_TOKEN_ATTRIBUTE ) );
    if ( !( token instanceof String ) || !accepted( (String) token ) ) {
      throw new FailedLoginException( "Pre-authentication token rejected" );
    }
    PentahoPrincipalProvider provider = (PentahoPrincipalProvider) options.get( OPTION_PRINCIPALS );
    Set<? extends Principal> found = provider.getPrincipals( simple.getUserID() );
    if ( found.isEmpty() ) {
      throw new FailedLoginException( "Unknown user: " + simple.getUserID() );
    }
    userId = simple.getUserID();
    principals = new LinkedHashSet<>( found );
    return true;
  }

  /**
   * Looks up the session's logical roles now, as Jackrabbit 2 did when a session logged in (its access manager decided
   * on the root at once). Oak builds a session's permissions only at its first decision; until then, platform code that
   * asks the role binding DAO with the session itself (ActionRoleBindingAuthorizationRule) finds nothing cached and
   * reads the tenant's bindings, which the user may not be allowed to read. Never fails the login.
   */
  private void warmSessionSupport() {
    Object support = options.get( OPTION_SESSION_SUPPORT );
    if ( !( support instanceof org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoSessionSupport ) ) {
      return;
    }
    String user = null;
    Set<String> groups = new LinkedHashSet<>();
    for ( Principal p : principals ) {
      if ( p instanceof org.apache.jackrabbit.oak.spi.security.principal.AdminPrincipal ) {
        return;
      }
      if ( p instanceof org.apache.jackrabbit.api.security.principal.GroupPrincipal
        || p instanceof org.apache.jackrabbit.oak.spi.security.principal.EveryonePrincipal ) {
        groups.add( p.getName() );
      } else if ( user == null ) {
        user = p.getName();
      }
    }
    if ( user == null ) {
      return;
    }
    try {
      ( (org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoSessionSupport) support )
        .magicAces( user, groups );
    } catch ( RuntimeException e ) {
      // the session's own decisions look them up again
    }
  }

  /** Compared in constant time, so the token cannot be guessed from response times. */
  private boolean accepted( String token ) {
    byte[] given = token.getBytes( StandardCharsets.UTF_8 );
    boolean match = false;
    for ( Object accepted : (Collection<?>) options.get( OPTION_TOKENS ) ) {
      match |= MessageDigest.isEqual( given, accepted.toString().getBytes( StandardCharsets.UTF_8 ) );
    }
    return match;
  }

  @Override
  public boolean commit() {
    if ( principals == null ) {
      return false;
    }
    subject.getPrincipals().addAll( principals );
    warmSessionSupport();
    setAuthInfo( new AuthInfoImpl( userId, Collections.emptyMap(), principals ), subject );
    return true;
  }

  @Override
  public boolean logout() throws LoginException {
    boolean loggedIn = principals != null;
    if ( loggedIn ) {
      subject.getPrincipals().removeAll( principals );
    }
    clearState();
    return loggedIn;
  }

  @Override
  protected void clearState() {
    super.clearState();
    userId = null;
    principals = null;
  }
}
