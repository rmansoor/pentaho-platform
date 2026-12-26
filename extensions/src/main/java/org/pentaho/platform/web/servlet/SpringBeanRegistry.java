/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.servlet;

import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.ext.Provider;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.glassfish.jersey.server.ResourceConfig;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.util.ClassUtils;

import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Finds the JAX-RS resource and provider beans of a Spring application context and hands them to a Jersey
 * {@link ResourceConfig}. Jersey gets the bean classes; {@link SpringBeanComponentProvider} makes it ask Spring for the
 * instances, so Spring keeps creating, wiring and scoping them.
 */
public final class SpringBeanRegistry {

  /** {@link ResourceConfig} property that carries the registry to {@link SpringBeanComponentProvider}. */
  public static final String PROPERTY = "org.pentaho.platform.web.servlet.jaxrs.springBeanRegistry";

  private static final Log logger = LogFactory.getLog( SpringBeanRegistry.class );

  private final ApplicationContext context;
  private final Map<Class<?>, String> beanNames = new LinkedHashMap<>();

  private SpringBeanRegistry( ApplicationContext context ) {
    this.context = context;
  }

  /**
   * Scans the context and registers each bean class that carries {@code @Path} or {@code @Provider} on the config.
   * The registry itself is stored as a config property. Does nothing when the context is null.
   */
  public static SpringBeanRegistry register( ResourceConfig config, ApplicationContext context ) {
    if ( context == null ) {
      return null;
    }
    SpringBeanRegistry registry = new SpringBeanRegistry( context );
    for ( String name : context.getBeanNamesForType( Object.class, true, false ) ) {
      Class<?> type = context.getType( name );
      if ( type == null ) {
        continue;
      }
      type = ClassUtils.getUserClass( type );
      if ( type.isInterface() || Modifier.isAbstract( type.getModifiers() ) || Application.class.isAssignableFrom( type )
        || !isJaxRsComponent( type ) ) {
        continue;
      }
      if ( registry.beanNames.containsKey( type ) ) {
        logger.warn( "More than one bean of type " + type.getName() + "; using '" + registry.beanNames.get( type )
          + "', ignoring '" + name + "'" );
        continue;
      }
      registry.beanNames.put( type, name );
      config.register( type );
    }
    config.property( PROPERTY, registry );
    return registry;
  }

  private static boolean isJaxRsComponent( Class<?> type ) {
    return AnnotationUtils.findAnnotation( type, Path.class ) != null
      || AnnotationUtils.findAnnotation( type, Provider.class ) != null;
  }

  public ApplicationContext getContext() {
    return context;
  }

  /** @return the name of the Spring bean that backs the given class, or null when the class is not a Spring bean */
  public String getBeanName( Class<?> type ) {
    return beanNames.get( type );
  }

  public Map<Class<?>, String> getBeanNames() {
    return Collections.unmodifiableMap( beanNames );
  }
}
