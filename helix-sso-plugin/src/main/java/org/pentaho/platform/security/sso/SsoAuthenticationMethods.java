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
package org.pentaho.platform.security.sso;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.web.http.security.AuthenticationMethod;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Publishes one {@link AuthenticationMethod} per configured identity provider, so
 * {@code GET /api/auth/methods} and the sign-in screens list "Sign in with ..." for each. Registered
 * in code because the number of providers comes from {@code sso.properties}; removed again when the
 * plugin's context closes.
 */
public class SsoAuthenticationMethods implements AutoCloseable {

  public static final String TYPE_OIDC = "oidc";

  private static final Log logger = LogFactory.getLog( SsoAuthenticationMethods.class );

  private final List<IPentahoObjectRegistration> registrations = new ArrayList<>();

  public SsoAuthenticationMethods( SsoSettings settings ) {
    this( settings, method -> PentahoSystem.registerObject( method, AuthenticationMethod.class ) );
  }

  SsoAuthenticationMethods( SsoSettings settings, Function<AuthenticationMethod, IPentahoObjectRegistration> register ) {
    publish( settings, register );
    // Settings saved from the console: the sign-in screens list the new providers at once.
    settings.onChange( () -> {
      synchronized ( this ) {
        close();
        publish( settings, register );
      }
    } );
  }

  private synchronized void publish( SsoSettings settings,
                                     Function<AuthenticationMethod, IPentahoObjectRegistration> register ) {
    for ( AuthenticationMethod method : methods( settings ) ) {
      registrations.add( register.apply( method ) );
      logger.info( "SSO sign-in method published: " + method );
    }
  }

  static List<AuthenticationMethod> methods( SsoSettings settings ) {
    List<AuthenticationMethod> out = new ArrayList<>();
    for ( SsoSettings.Registration r : settings.registrations() ) {
      if ( !settings.showOnSignIn( r.id ) ) {
        // no button; the provider's own sign-in address and bearer tokens still work
        continue;
      }
      out.add( new AuthenticationMethod( r.id, TYPE_OIDC, r.displayName, r.startUrl(), settings.autoRedirect() ) );
    }
    return out;
  }

  @Override
  public synchronized void close() {
    for ( IPentahoObjectRegistration registration : registrations ) {
      try {
        registration.remove();
      } catch ( RuntimeException e ) {
        logger.warn( "Could not remove an SSO sign-in method", e );
      }
    }
    registrations.clear();
  }
}
