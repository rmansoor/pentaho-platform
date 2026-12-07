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
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.security.authentication.AccountStatusException;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The "authentication provider" slot of the platform's {@code authenticationManager}. Its provider
 * list is fixed when the system context starts, before plugins load; this provider looks up, per
 * call, every {@link AuthenticationProvider} a plugin publishes with attribute
 * {@code helix.auth-provider=true} (e.g. the Helix SSO plugin's personal-access-token provider) and
 * asks each in turn, the way {@code ProviderManager} does: the first result wins; an account-status
 * or internal error stops the search; otherwise the last failure is reported. Returns {@code null}
 * (abstain) when none is installed, none supports the token, or every provider abstains.
 */
public class AuthenticationProviderSlot implements AuthenticationProvider {

  public static final String PROVIDER_ATTRIBUTE = "helix.auth-provider";

  private static final Log logger = LogFactory.getLog( AuthenticationProviderSlot.class );

  private final Supplier<List<AuthenticationProvider>> lookup;

  public AuthenticationProviderSlot() {
    this( () -> PentahoSystem.getAll( AuthenticationProvider.class, null, Map.of( PROVIDER_ATTRIBUTE, "true" ) ) );
  }

  AuthenticationProviderSlot( Supplier<List<AuthenticationProvider>> lookup ) {
    this.lookup = lookup;
  }

  @Override
  public Authentication authenticate( Authentication authentication ) throws AuthenticationException {
    List<AuthenticationProvider> providers = providers();
    AuthenticationException last = null;
    for ( AuthenticationProvider provider : providers ) {
      if ( provider == this || !provider.supports( authentication.getClass() ) ) {
        continue;
      }
      try {
        Authentication result = provider.authenticate( authentication );
        if ( result != null ) {
          return result;
        }
      } catch ( AccountStatusException | InternalAuthenticationServiceException e ) {
        throw e;
      } catch ( AuthenticationException e ) {
        last = e;
      }
    }
    if ( last != null ) {
      throw last;
    }
    return null;
  }

  @Override
  public boolean supports( Class<?> authentication ) {
    return true;
  }

  private List<AuthenticationProvider> providers() {
    try {
      List<AuthenticationProvider> providers = lookup.get();
      return providers == null ? List.of() : providers;
    } catch ( RuntimeException e ) {
      logger.error( "Could not look up plugin authentication providers; the slot abstains", e );
      return List.of();
    }
  }
}
