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

package org.pentaho.platform.engine.security.authorization;

import java.util.function.Supplier;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Who is asking, for a rule that applies (CWBA-719), as Spring Security's security interceptors found it: nobody signed
 * in fails with {@code AuthenticationCredentialsNotFoundException} (the supplier's own), and a sign-in that isn't yet
 * authenticated goes through the authentication manager first, the result taking its place in the security context.
 */
public final class SignedIn {

  private SignedIn() {
  }

  public static Authentication of( Supplier<Authentication> authentication, AuthenticationManager manager ) {
    Authentication who = authentication.get();
    if ( who.isAuthenticated() || manager == null ) {
      return who;
    }
    Authentication checked = manager.authenticate( who );
    SecurityContextHolder.getContext().setAuthentication( checked );
    return checked;
  }
}
