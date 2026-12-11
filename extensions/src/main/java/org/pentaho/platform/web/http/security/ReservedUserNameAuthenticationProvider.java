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
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;

/**
 * First in the {@code authenticationManager}'s list: refuses a sign-in under the reserved repository admin name
 * (CWBA-183) before any directory is asked, and abstains otherwise. It throws an account-status exception because
 * {@code ProviderManager} stops at one; any other {@code AuthenticationException} would let the next provider
 * (JCR, LDAP, JDBC) sign the user in.
 */
public class ReservedUserNameAuthenticationProvider implements AuthenticationProvider {

  private static final Log logger = LogFactory.getLog( ReservedUserNameAuthenticationProvider.class );

  private final ReservedUserNames reserved;

  public ReservedUserNameAuthenticationProvider( ReservedUserNames reserved ) {
    this.reserved = reserved;
  }

  @Override
  public Authentication authenticate( Authentication authentication ) throws AuthenticationException {
    if ( reserved.isReserved( authentication.getName() ) ) {
      logger.warn( "Refused a sign-in under the reserved repository admin user name" );
      throw new DisabledException( "This account can't sign in" );
    }
    return null;
  }

  @Override
  public boolean supports( Class<?> authentication ) {
    return true;
  }
}
