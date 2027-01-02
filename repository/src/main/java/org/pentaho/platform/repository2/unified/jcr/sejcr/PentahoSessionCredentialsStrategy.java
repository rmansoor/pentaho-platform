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



package org.pentaho.platform.repository2.unified.jcr.sejcr;

import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.mt.ITenantedPrincipleNameResolver;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.repository2.unified.jcr.JcrTenantUtils;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.Assert;

import javax.jcr.Credentials;
import javax.jcr.SimpleCredentials;
import java.util.TreeSet;

/**
 * A {@link CredentialsStrategy} that creates credentials from the current {@link IPentahoSession}.
 * 
 * @author mlowery
 */
public class PentahoSessionCredentialsStrategy implements CredentialsStrategy {

  // ~ Static fields/initializers
  // ======================================================================================

  private static final String ATTR_PRE_AUTHENTICATION_TOKEN = "pre_authentication_token"; //$NON-NLS-1$

  private static final char[] PASSWORD = "ingnored".toCharArray(); //$NON-NLS-1$

  /**
   * The roles the request runs with, as a credentials attribute: the session pool keeps sessions opened with
   * different roles apart, since a session keeps the roles it was opened with.
   */
  public static final String ATTR_ROLES = "pentaho_roles"; //$NON-NLS-1$

  // ~ Instance fields
  // =================================================================================================

  private String preAuthenticationToken;
  private ITenantedPrincipleNameResolver tenantedUserNameUtils;

  // ~ Constructors
  // ====================================================================================================

  public PentahoSessionCredentialsStrategy( final String preAuthenticationToken,
      final ITenantedPrincipleNameResolver tenantedUserNameUtils ) {
    super();
    Assert.hasText( preAuthenticationToken, "The pre-authentication token must not be null or empty. Ensure a valid token is provided." );
    this.preAuthenticationToken = preAuthenticationToken;
    this.tenantedUserNameUtils = tenantedUserNameUtils;
  }

  // ~ Methods
  // =========================================================================================================

  public Credentials getCredentials() {
    String userId = getUserId();
    SimpleCredentials creds = new SimpleCredentials( userId, PASSWORD );
    creds.setAttribute( ATTR_PRE_AUTHENTICATION_TOKEN, preAuthenticationToken );
    String roles = currentRoles();
    if ( roles != null ) {
      creds.setAttribute( ATTR_ROLES, roles );
    }
    return creds;
  }

  /** The current authentication's authorities, sorted, one per line; null without an authentication. */
  static String currentRoles() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if ( auth == null || auth.getAuthorities() == null ) {
      return null;
    }
    TreeSet<String> names = new TreeSet<>();
    for ( GrantedAuthority a : auth.getAuthorities() ) {
      if ( a != null && a.getAuthority() != null ) {
        names.add( a.getAuthority() );
      }
    }
    return String.join( "\n", names );
  }

  private String getUserId() {
    IPentahoSession pentahoSession = PentahoSessionHolder.getSession();
    Assert.state( pentahoSession != null, "this method cannot be called with a null IPentahoSession" );
    return JcrTenantUtils.getTenantedUser( pentahoSession.getName() );
  }
}
