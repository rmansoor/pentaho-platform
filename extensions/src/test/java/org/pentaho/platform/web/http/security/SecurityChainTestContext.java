/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */
package org.pentaho.platform.web.http.security;

import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.GenericBeanDefinition;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.security.authentication.AnonymousAuthenticationProvider;
import org.springframework.security.authentication.ProviderManager;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import java.io.File;
import java.util.Arrays;

/**
 * Loads the real {@code applicationContext-spring-security.xml} and the real role voter definition, and replaces the
 * beans that need a running server with test doubles. The doubles are: the CSRF and CORS filters of the neighbouring
 * context files, and the authentication manager (whose provider list comes from the running platform).
 */
final class SecurityChainTestContext {

  private static final String SYSTEM_DIR =
    "assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/";

  private SecurityChainTestContext() {
  }

  /** Marker so tests can tell the stand-ins apart from the real filters. */
  static class PassThroughFilter implements Filter {
    private final String name;

    PassThroughFilter( String name ) {
      this.name = name;
    }

    @Override public void doFilter( jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res,
                                    FilterChain chain ) throws java.io.IOException, jakarta.servlet.ServletException {
      chain.doFilter( req, res );
    }

    @Override public String toString() {
      return name;
    }
  }

  static File repoFile( String relative ) {
    File dir = new File( System.getProperty( "user.dir" ) ).getAbsoluteFile();
    while ( dir != null ) {
      File candidate = new File( dir, relative );
      if ( candidate.exists() ) {
        return candidate;
      }
      dir = dir.getParentFile();
    }
    throw new IllegalStateException( "Cannot find " + relative + " above " + System.getProperty( "user.dir" ) );
  }

  static GenericApplicationContext load() {
    GenericApplicationContext ctx = new GenericApplicationContext();
    XmlBeanDefinitionReader reader = new XmlBeanDefinitionReader( ctx );
    Resource security = new FileSystemResource( repoFile( SYSTEM_DIR + "applicationContext-spring-security.xml" ) );
    Resource authorization =
      new FileSystemResource( repoFile( SYSTEM_DIR + "applicationContext-common-authorization.xml" ) );
    reader.loadBeanDefinitions( security );
    reader.loadBeanDefinitions( authorization );

    // Beans declared in the CSRF and CORS context files, which need the running platform.
    ctx.registerBeanDefinition( "csrfGateFilter", filterDef( "csrfGateFilter" ) );
    ctx.registerBeanDefinition( "corsFilter", filterDef( "corsFilter" ) );

    // Used only by preAuthenticatedSecurityFilter, which no chain references.
    ctx.registerBeanDefinition( "PreAuthenticatedSessionHolder", BeanDefinitionBuilder.genericBeanDefinition(
      org.pentaho.platform.web.http.PreAuthenticatedSessionHolder.class ).getBeanDefinition() );

    // The real manager is a ProviderManager over a provider fetched from the running platform.
    GenericBeanDefinition manager = new GenericBeanDefinition();
    manager.setBeanClass( ProviderManager.class );
    manager.getConstructorArgumentValues().addGenericArgumentValue(
      Arrays.asList( new AnonymousAuthenticationProvider( "foobar" ) ) );
    ctx.registerBeanDefinition( "authenticationManager", manager );

    ctx.refresh();
    return ctx;
  }

  private static GenericBeanDefinition filterDef( String name ) {
    return (GenericBeanDefinition) BeanDefinitionBuilder.genericBeanDefinition( PassThroughFilter.class )
      .addConstructorArgValue( name ).getBeanDefinition();
  }
}
