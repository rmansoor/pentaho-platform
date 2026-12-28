/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
