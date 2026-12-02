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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import javax.jcr.Credentials;
import javax.jcr.SimpleCredentials;
import javax.security.auth.Subject;
import javax.security.auth.callback.CallbackHandler;
import javax.security.auth.callback.UnsupportedCallbackException;
import javax.security.auth.login.AppConfigurationEntry;
import javax.security.auth.login.Configuration;

import org.apache.jackrabbit.oak.api.ContentRepository;
import org.apache.jackrabbit.oak.security.authentication.AuthenticationConfigurationImpl;
import org.apache.jackrabbit.oak.spi.security.authentication.JaasLoginContext;
import org.apache.jackrabbit.oak.spi.security.authentication.LoginContextProvider;
import org.apache.jackrabbit.oak.spi.security.authentication.callback.CredentialsCallback;

/**
 * Oak's authentication with Pentaho's login (CWBA-121). Credentials carrying the pre-authentication token attribute
 * ({@code pre_authentication_token}, PentahoSessionCredentialsStrategy) go to {@link PentahoPreAuthLoginModule},
 * through a JAAS configuration of their own (the JVM-wide one, which Tomcat also uses, is not touched). Any other
 * credentials use Oak's own login, so Oak's admin and system logins keep working.
 */
public class PentahoAuthenticationConfiguration extends AuthenticationConfigurationImpl {

  /** PentahoSessionCredentialsStrategy.ATTR_PRE_AUTHENTICATION_TOKEN. */
  public static final String DEFAULT_TOKEN_ATTRIBUTE = "pre_authentication_token";

  static final String APP_NAME = "pentaho.oak";

  private final Collection<String> tokens;

  private final String tokenAttribute;

  private final PentahoPrincipalProvider principals;

  private volatile org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoSessionSupport
    sessionSupport;

  /** @param sessionSupport asked for each Pentaho session's magic ACEs when it logs in (CWBA-124); optional */
  public void setSessionSupport(
    org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoSessionSupport sessionSupport ) {
    this.sessionSupport = sessionSupport;
  }

  /**
   * @param tokens     the accepted pre-authentication tokens (repository.xml's preAuthenticationTokens)
   * @param principals the Pentaho users and roles, and the admin id
   */
  public PentahoAuthenticationConfiguration( Collection<String> tokens, PentahoPrincipalProvider principals ) {
    this( tokens, DEFAULT_TOKEN_ATTRIBUTE, principals );
  }

  public PentahoAuthenticationConfiguration( Collection<String> tokens, String tokenAttribute,
                                             PentahoPrincipalProvider principals ) {
    if ( tokens == null || tokens.isEmpty() ) {
      throw new IllegalArgumentException( "At least one pre-authentication token is needed" );
    }
    this.tokens = new ArrayList<>( tokens );
    this.tokenAttribute = tokenAttribute;
    this.principals = principals;
  }

  @Override
  public LoginContextProvider getLoginContextProvider( ContentRepository contentRepository ) {
    LoginContextProvider oak = super.getLoginContextProvider( contentRepository );
    Configuration pentaho = new Configuration() {
      @Override
      public AppConfigurationEntry[] getAppConfigurationEntry( String name ) {
        Map<String, Object> options = new HashMap<>();
        options.put( PentahoPreAuthLoginModule.OPTION_TOKENS, tokens );
        options.put( PentahoPreAuthLoginModule.OPTION_TOKEN_ATTRIBUTE, tokenAttribute );
        options.put( PentahoPreAuthLoginModule.OPTION_PRINCIPALS, principals );
        if ( sessionSupport != null ) {
          options.put( PentahoPreAuthLoginModule.OPTION_SESSION_SUPPORT, sessionSupport );
        }
        return new AppConfigurationEntry[] { new AppConfigurationEntry( PentahoPreAuthLoginModule.class.getName(),
          AppConfigurationEntry.LoginModuleControlFlag.REQUIRED, options ) };
      }
    };
    return ( credentials, workspaceName ) -> {
      if ( !isPentaho( credentials ) ) {
        // only Oak's pre-authenticated system logins (no credentials, a system subject): Pentaho logs in with a token
        // and never as a guest, as one of Oak's own users or with an Oak login token (security review, CWBA-120)
        // the system subject is checked here, not left to the JAAS configuration Oak finds: a configuration with Oak's
        // guest login module would turn a credential-less login into an anonymous session (review of #15)
        if ( credentials != null || !isSystemSubject() ) {
          throw new javax.security.auth.login.LoginException( "Only Pentaho's pre-authenticated logins are accepted" );
        }
        return oak.getLoginContext( null, workspaceName );
      }
      CallbackHandler handler = callbacks -> {
        for ( javax.security.auth.callback.Callback c : callbacks ) {
          if ( c instanceof CredentialsCallback ) {
            ( (CredentialsCallback) c ).setCredentials( credentials );
          } else {
            throw new UnsupportedCallbackException( c );
          }
        }
      };
      return new JaasLoginContext( APP_NAME, new Subject(), handler, pentaho );
    };
  }

  private boolean isPentaho( Credentials credentials ) {
    return credentials instanceof SimpleCredentials
      && ( (SimpleCredentials) credentials ).getAttribute( tokenAttribute ) != null;
  }

  /** For the principal configuration: the same provider the logins use. */
  public PentahoPrincipalProvider getPentahoPrincipals() {
    return principals;
  }


  /** The calling code runs as Oak's system subject (Subject.doAs with a SystemPrincipal). */
  @SuppressWarnings( "removal" )
  static boolean isSystemSubject() {
    javax.security.auth.Subject subject =
      javax.security.auth.Subject.getSubject( java.security.AccessController.getContext() );
    return subject != null && !subject.getPrincipals(
      org.apache.jackrabbit.oak.spi.security.principal.SystemPrincipal.class ).isEmpty();
  }
}
