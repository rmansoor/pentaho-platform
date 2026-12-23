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

package org.pentaho.platform.web.http.api.resources;

import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.pentaho.platform.web.http.security.AuthenticationProviderSlot;
import org.springframework.security.authentication.AnonymousAuthenticationProvider;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;

import java.util.List;

/**
 * Does a local administrator sign-in work without the plugins that take part in signing in (CWBA-562)? Asks only the
 * platform's own providers of the {@code authenticationManager} (the configured user store: repository, LDAP or JDBC,
 * and the reserved-name guard), never the plugin slot (SSO access tokens) or the anonymous provider. The account must
 * hold Administer Security.
 */
public class LocalAdministratorCheck {

  /** @return true when {@code user} signs in with {@code password} without SSO and is an administrator */
  public boolean passes( String user, String password ) {
    if ( user == null || user.isBlank() || password == null || password.isEmpty() ) {
      return false;
    }
    IPentahoSession session = PentahoSessionHolder.getSession();
    ProviderManager manager = PentahoSystem.get( ProviderManager.class, "authenticationManager", session );
    if ( manager == null ) {
      return false;
    }
    Authentication result = authenticate( localProviders( manager.getProviders() ), user, password );
    return result != null && isAdministrator( result );
  }

  static List<AuthenticationProvider> localProviders( List<AuthenticationProvider> all ) {
    return all.stream()
      .filter( p -> !( p instanceof AuthenticationProviderSlot ) && !( p instanceof AnonymousAuthenticationProvider ) )
      .toList();
  }

  /** Like ProviderManager: the first result wins, any refusal ends it. */
  static Authentication authenticate( List<AuthenticationProvider> providers, String user, String password ) {
    UsernamePasswordAuthenticationToken request = new UsernamePasswordAuthenticationToken( user, password );
    for ( AuthenticationProvider p : providers ) {
      if ( !p.supports( request.getClass() ) ) {
        continue;
      }
      try {
        Authentication r = p.authenticate( request );
        if ( r != null && r.isAuthenticated() ) {
          return r;
        }
      } catch ( AuthenticationException e ) {
        return null;
      }
    }
    return null;
  }

  protected boolean isAdministrator( Authentication a ) {
    List<String> roles = a.getAuthorities().stream().map( GrantedAuthority::getAuthority ).toList();
    IRoleAuthorizationPolicyRoleBindingDao bindings = PentahoSystem.get( IRoleAuthorizationPolicyRoleBindingDao.class );
    return bindings != null && bindings.getBoundLogicalRoleNames( roles ).contains( AdministerSecurityAction.NAME );
  }
}
