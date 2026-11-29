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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.platform;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.security.Principal;

import javax.jcr.Credentials;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.apache.jackrabbit.api.JackrabbitSession;
import org.apache.jackrabbit.api.security.user.User;
import org.apache.jackrabbit.api.security.user.UserManager;
import org.apache.jackrabbit.oak.spi.security.principal.PrincipalImpl;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.repository2.unified.jcr.sejcr.CredentialsStrategySessionFactory;
import org.pentaho.platform.security.userroledao.jackrabbit.UserManagerProvider;

/**
 * Pentaho's users and roles on Oak (CWBA-121), through the standard Jackrabbit user API only:
 * <ul>
 * <li>one user manager (Oak's), with users and groups at Jackrabbit 2's paths (OakRepositoryBackend); each tenant's
 * are created under the tenant's own folder (intermediate path {@code pentaho/<tenant>}), where Jackrabbit 2 put them,
 * so migrated and new users sit side by side. Lookups by id work across tenants; the DAO filters lists by tenant.</li>
 * <li>passwords: Pentaho hashes them itself (DefaultPentahoPasswordEncoder) and checks them itself; Oak would hash
 * such a hash again, so {@link #storePassword} has {@link PentahoPasswordHashHook} store it as given, and the stored
 * hash is read back for Pentaho's encoder to check.</li>
 * </ul>
 */
public class OakUserManagerProvider implements UserManagerProvider {

  /** Oak's name for the Jackrabbit {@code rep} namespace URI. */
  private static final String REP_URI = "internal";

  @Override
  public UserManager getUserManager( ITenant tenant, Session session ) throws RepositoryException {
    Session target = unwrap( session );
    if ( !( target instanceof JackrabbitSession ) ) {
      throw new RepositoryException( "Not a Jackrabbit session: " + target.getClass().getName() );
    }
    return ( (JackrabbitSession) target ).getUserManager();
  }

  @Override
  public String getIntermediatePath( ITenant tenant ) {
    String root = tenant.getRootFolderAbsolutePath();
    return root == null ? "" : root.startsWith( "/" ) ? root.substring( 1 ) : root;
  }

  @Override
  public String getPrincipalNameProperty( Session session ) throws RepositoryException {
    return unwrap( session ).getNamespacePrefix( REP_URI ) + ":principalName";
  }

  /**
   * Oak hands out the stored hash as a package-private Credentials class with a public {@code getPasswordHash()};
   * anything else gives null, which no password matches.
   */
  @Override
  public String getStoredPassword( User user ) throws RepositoryException {
    Credentials credentials = user.getCredentials();
    if ( credentials == null ) {
      return null;
    }
    try {
      Method hash = credentials.getClass().getMethod( "getPasswordHash" );
      hash.setAccessible( true );
      Object value = hash.invoke( credentials );
      return value == null ? null : value.toString();
    } catch ( ReflectiveOperationException | RuntimeException e ) {
      return null;
    }
  }

  /**
   * Oak hashes every password set through the user API, so a hash from Pentaho's encoder would be hashed again;
   * mark it instead, and {@link PentahoPasswordHashHook} stores it as given on commit. Plain-text passwords are left
   * to Oak to hash.
   */
  @Override
  public void storePassword( User user, String password, Session session ) throws RepositoryException {
    if ( password != null && !org.apache.jackrabbit.oak.spi.security.user.util.PasswordUtil
      .isPlainTextPassword( password ) ) {
      user.setProperty( PentahoPasswordHashHook.MARKER, unwrap( session ).getValueFactory().createValue( password ) );
    }
  }

  /**
   * Oak's user manager does not save changes itself, as Jackrabbit 2's did, and Oak has no XA transactions that would
   * commit them: save, so the change lands as it did on Jackrabbit 2 (where it was persisted at once).
   */
  @Override
  public void persist( Session session ) throws RepositoryException {
    unwrap( session ).save();
  }

  @Override
  public Principal createPrincipal( String name ) {
    return new PrincipalImpl( name );
  }

  /** Pentaho's sessions are proxies (CredentialsStrategySessionFactory) that only implement Session. */
  static Session unwrap( Session session ) {
    if ( Proxy.isProxyClass( session.getClass() ) ) {
      InvocationHandler handler = Proxy.getInvocationHandler( session );
      if ( handler instanceof CredentialsStrategySessionFactory.LogoutSuppressingInvocationHandler ) {
        return ( (CredentialsStrategySessionFactory.LogoutSuppressingInvocationHandler) handler ).getTargetSession();
      }
    }
    return session;
  }
}
