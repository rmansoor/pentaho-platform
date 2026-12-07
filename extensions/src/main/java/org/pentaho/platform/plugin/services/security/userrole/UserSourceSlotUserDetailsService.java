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

package org.pentaho.platform.plugin.services.security.userrole;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.repository2.unified.jcr.JcrTenantUtils;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The "user-source" slot of the {@link ChainedUserDetailsService}: asks every
 * {@link UserDetailsService} a plugin publishes with {@code helix.user-source=true} (e.g. the Helix SSO
 * federated store), with the tenant part of the name removed, so plugins only see plain user names.
 * <p>
 * Needed besides {@link UserSourceSlotUserRoleListService}: the repository's principal provider loads
 * the signed-in user through the {@code UserDetailsService} to find its roles; a user unknown there
 * gets no role principals and is refused the JCR workspace.
 * <p>
 * Sources must return users whose password can never match (federated users have none), because the
 * same chain backs the form-login provider.
 */
public class UserSourceSlotUserDetailsService implements UserDetailsService {

  private static final Log logger = LogFactory.getLog( UserSourceSlotUserDetailsService.class );

  private final Supplier<List<UserDetailsService>> lookup;

  public UserSourceSlotUserDetailsService() {
    this( () -> PentahoSystem.getAll( UserDetailsService.class, null,
      Map.of( UserSourceSlotUserRoleListService.USER_SOURCE_ATTRIBUTE, "true" ) ) );
  }

  UserSourceSlotUserDetailsService( Supplier<List<UserDetailsService>> lookup ) {
    this.lookup = lookup;
  }

  @Override
  public UserDetails loadUserByUsername( String username ) throws UsernameNotFoundException {
    List<UserDetailsService> sources;
    try {
      sources = lookup.get();
    } catch ( RuntimeException e ) {
      logger.warn( "Could not look up plugin user sources", e );
      sources = List.of();
    }
    if ( sources != null && !sources.isEmpty() ) {
      String name = plainName( username );
      for ( UserDetailsService source : sources ) {
        if ( source == this ) {
          continue;
        }
        try {
          UserDetails user = source.loadUserByUsername( name );
          if ( user != null ) {
            return user;
          }
        } catch ( UsernameNotFoundException e ) {
          // next source
        } catch ( RuntimeException e ) {
          logger.warn( "User source " + source.getClass().getName() + " failed; skipped", e );
        }
      }
    }
    throw new UsernameNotFoundException( "User not found in any user source" );
  }

  static String plainName( String username ) {
    try {
      return JcrTenantUtils.isTenantedUser( username ) ? JcrTenantUtils.getPrincipalName( username, true ) : username;
    } catch ( RuntimeException e ) {
      return username;
    }
  }
}
