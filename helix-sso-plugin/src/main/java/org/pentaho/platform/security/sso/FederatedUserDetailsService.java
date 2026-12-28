/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * The {@link FederatedUserStore} as a {@link UserDetailsService}, published into the platform's
 * user-source slot. The password is a random value made at start-up and never stored or shown: the
 * same chain backs the form-login provider, and a federated user must never sign in with a password.
 */
public class FederatedUserDetailsService implements UserDetailsService {

  private final FederatedUserStore store;
  private final String unusablePassword;

  public FederatedUserDetailsService( FederatedUserStore store ) {
    this.store = store;
    byte[] random = new byte[ 32 ];
    new SecureRandom().nextBytes( random );
    this.unusablePassword = "{sso-no-password}" + HexFormat.of().formatHex( random );
  }

  @Override
  public UserDetails loadUserByUsername( String username ) throws UsernameNotFoundException {
    if ( !store.knows( username ) ) {
      throw new UsernameNotFoundException( "Not a federated user" );
    }
    List<GrantedAuthority> authorities = new ArrayList<>();
    for ( String role : store.rolesFor( username ) ) {
      authorities.add( new SimpleGrantedAuthority( role ) );
    }
    return new User( username, unusablePassword, authorities );
  }
}
