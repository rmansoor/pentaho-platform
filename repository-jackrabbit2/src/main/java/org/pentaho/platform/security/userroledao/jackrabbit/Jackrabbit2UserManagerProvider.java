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

package org.pentaho.platform.security.userroledao.jackrabbit;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.security.Principal;
import java.util.Properties;

import javax.jcr.Credentials;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.apache.jackrabbit.api.security.user.User;
import org.apache.jackrabbit.api.security.user.UserManager;
import org.apache.jackrabbit.core.SessionImpl;
import org.apache.jackrabbit.core.security.authentication.CryptedSimpleCredentials;
import org.apache.jackrabbit.core.security.principal.PrincipalImpl;
import org.apache.jackrabbit.core.security.user.PentahoUserManagerImpl;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.repository2.unified.jcr.sejcr.CredentialsStrategySessionFactory;

/**
 * The Jackrabbit 2 way, as AbstractJcrBackedUserRoleDao always did it: a {@link PentahoUserManagerImpl} whose users and
 * groups folders are the tenant's own (so nothing needs an intermediate path), stored password hashes read from
 * {@link CryptedSimpleCredentials}.
 */
public class Jackrabbit2UserManagerProvider implements UserManagerProvider {

  @Override
  public UserManager getUserManager( ITenant tenant, Session session ) throws RepositoryException {
    Properties tenantProperties = new Properties();
    tenantProperties.put( PentahoUserManagerImpl.PARAM_USERS_PATH, PentahoUserManagerImpl.USERS_PATH
      + tenant.getRootFolderAbsolutePath() );
    tenantProperties.put( PentahoUserManagerImpl.PARAM_GROUPS_PATH, PentahoUserManagerImpl.GROUPS_PATH
      + tenant.getRootFolderAbsolutePath() );
    return new PentahoUserManagerImpl( sessionImpl( session ), session.getUserID(),
      tenantProperties );
  }

  @Override
  public String getIntermediatePath( ITenant tenant ) {
    return "";
  }

  @Override
  public String getPrincipalNameProperty( Session session ) throws RepositoryException {
    return sessionImpl( session ).getJCRName( AbstractJcrBackedUserRoleDao
      .P_PRINCIPAL_NAME );
  }

  @Override
  public String getStoredPassword( User user ) throws RepositoryException {
    Credentials credentials = user.getCredentials();
    return credentials instanceof CryptedSimpleCredentials
      ? new String( ( (CryptedSimpleCredentials) credentials ).getPassword() ) : null;
  }

  /** Nothing to do: PentahoUserManagerImpl already stores a hashed password as given. */
  @Override
  public void storePassword( User user, String password, Session session ) {
  }

  /** Nothing to do: Jackrabbit 2's user manager has already persisted the change (auto-save). */
  @Override
  public void persist( Session session ) {
  }

  @Override
  public Principal createPrincipal( String name ) {
    return new PrincipalImpl( name );
  }

  /**
   * Our sessions are wrapped in a JDK dynamic proxy, but PentahoUserManagerImpl is written against Jackrabbit 2's
   * SessionImpl: unwraps the proxy.
   */
  static SessionImpl sessionImpl( Session session ) {
    Session target = session;
    if ( Proxy.isProxyClass( session.getClass() ) ) {
      InvocationHandler handler = Proxy.getInvocationHandler( session );
      if ( handler instanceof CredentialsStrategySessionFactory.LogoutSuppressingInvocationHandler ) {
        target = ( (CredentialsStrategySessionFactory.LogoutSuppressingInvocationHandler) handler ).getTargetSession();
      }
    }
    if ( target instanceof SessionImpl ) {
      return (SessionImpl) target;
    }
    throw new IllegalStateException( "Session is not a SessionImpl or a proxy of one." );
  }
}
