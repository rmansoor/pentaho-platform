/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.servlet;

import jakarta.ws.rs.core.Configuration;
import org.glassfish.jersey.internal.inject.Binding;
import org.glassfish.jersey.internal.inject.Bindings;
import org.glassfish.jersey.internal.inject.InjectionManager;
import org.glassfish.jersey.server.spi.ComponentProvider;
import org.springframework.context.ApplicationContext;

import java.util.Set;
import java.util.function.Supplier;

/**
 * Jersey component provider that serves JAX-RS resource and provider classes from a Spring application context.
 * It only acts when the application carries a {@link SpringBeanRegistry} (see {@link SpringBeanRegistry#PROPERTY}) that
 * knows the class, so other Jersey applications in the same JVM are not affected.
 * <p>
 * Each lookup asks Spring for the bean, so prototype, request and session scoped beans get a new or scoped instance.
 * Jersey's own injection ({@code @Context} and the like) is applied to the bean after Spring has wired it.
 */
public class SpringBeanComponentProvider implements ComponentProvider {

  private InjectionManager injectionManager;
  private SpringBeanRegistry registry;

  @Override
  public void initialize( InjectionManager injectionManager ) {
    this.injectionManager = injectionManager;
    Configuration configuration = injectionManager.getInstance( Configuration.class );
    Object value = configuration == null ? null : configuration.getProperty( SpringBeanRegistry.PROPERTY );
    this.registry = value instanceof SpringBeanRegistry ? (SpringBeanRegistry) value : null;
  }

  @Override
  @SuppressWarnings( { "unchecked", "rawtypes" } )
  public boolean bind( Class<?> component, Set<Class<?>> providerContracts ) {
    if ( registry == null ) {
      return false;
    }
    String beanName = registry.getBeanName( component );
    if ( beanName == null ) {
      return false;
    }
    Binding binding = Bindings.supplier( new BeanSupplier( registry.getContext(), beanName ) );
    binding.to( component );
    for ( Class<?> contract : providerContracts ) {
      binding.to( contract );
    }
    injectionManager.register( binding );
    return true;
  }

  @Override
  public void done() {
    // nothing to release
  }

  private class BeanSupplier implements Supplier<Object> {
    private final ApplicationContext context;
    private final String beanName;
    private final boolean singleton;
    private volatile boolean injected;

    BeanSupplier( ApplicationContext context, String beanName ) {
      this.context = context;
      this.beanName = beanName;
      this.singleton = context.isSingleton( beanName );
    }

    @Override
    public Object get() {
      Object bean = context.getBean( beanName );
      if ( !singleton ) {
        injectionManager.inject( bean );
      } else if ( !injected ) {
        synchronized ( this ) {
          if ( !injected ) {
            injectionManager.inject( bean );
            injected = true;
          }
        }
      }
      return bean;
    }
  }
}
