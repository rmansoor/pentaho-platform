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

import java.util.Locale;
import java.util.Map;

/**
 * A registration's restrictions on who may sign in, applied to the claims of a browser sign-in's ID
 * token and of an API bearer token alike, so neither path lets in someone the other refuses:
 * <ul>
 *   <li>an {@code email} user name must be {@code email_verified}, unless {@code trust-unverified-email};</li>
 *   <li>the user's Entra tenant ({@code tid}) must be in {@code allowed-tenants};</li>
 *   <li>their domain (Google's {@code hd}, else a verified email's domain) must be in {@code allowed-domains}.</li>
 * </ul>
 * A claim the rules need but the token lacks refuses it: an access token must carry them too.
 */
final class SignInRules {

  /** A refusal: {@link #code} is one of {@link HelixOidcUserService}'s error codes. */
  static final class Refused extends RuntimeException {
    final String code;

    Refused( String code, String message ) {
      super( message );
      this.code = code;
    }
  }

  private SignInRules() {
  }

  /**
   * @param r      the registration the token came through
   * @param claims the token's claims
   * @param name   the user name taken from them
   * @throws Refused when a rule refuses the user
   */
  static void check( SsoSettings.Registration r, Map<String, Object> claims, String name ) {
    boolean emailTrusted = r.trustUnverifiedEmail || Claims.isTrue( claims, "email_verified" );
    if ( "email".equals( r.userNameClaim ) && !emailTrusted ) {
      throw new Refused( HelixOidcUserService.UNVERIFIED_EMAIL, "the identity provider has not verified the email address '"
        + name + "' (see sso.registration." + r.id + ".trust-unverified-email)" );
    }
    if ( !r.allowedTenants.isEmpty() && !r.allowedTenants.contains( "*" ) ) {
      String tenant = Claims.string( claims, "tid" );
      if ( tenant == null || !r.allowedTenants.contains( tenant.toLowerCase( Locale.ROOT ) ) ) {
        throw new Refused( HelixOidcUserService.TENANT_NOT_ALLOWED, "the user's directory (tenant " + tenant
          + ") is not in sso.registration." + r.id + ".allowed-tenants" );
      }
    }
    if ( !r.allowedDomains.isEmpty() && !r.allowedDomains.contains( "*" ) ) {
      // hd: the Google Workspace domain, which Google sets only for Workspace accounts
      String domain = r.kind == IdentityProviders.Kind.GOOGLE ? Claims.string( claims, "hd" ) : null;
      if ( domain == null ) {
        String email = Claims.string( claims, "email" );
        int at = email == null ? -1 : email.lastIndexOf( '@' );
        domain = at > 0 && emailTrusted ? email.substring( at + 1 ) : null;
      }
      if ( domain == null || !r.allowedDomains.contains( domain.toLowerCase( Locale.ROOT ) ) ) {
        throw new Refused( HelixOidcUserService.DOMAIN_NOT_ALLOWED, "the user's domain ("
          + ( domain == null ? "none verified" : domain ) + ") is not in sso.registration." + r.id + ".allowed-domains" );
      }
    }
  }
}
