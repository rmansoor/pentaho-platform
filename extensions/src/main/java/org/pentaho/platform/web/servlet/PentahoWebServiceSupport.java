/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.servlet;

import com.sun.xml.ws.transport.http.servlet.ServletAdapter;
import com.sun.xml.ws.transport.http.servlet.ServletAdapterList;
import com.sun.xml.ws.transport.http.servlet.WSServletDelegate;
import jakarta.servlet.ServletContext;
import org.springframework.context.ApplicationContext;

/**
 * Builds Metro's servlet delegate from the {@link PentahoWebServiceBinding} beans of a Spring context.
 */
final class PentahoWebServiceSupport {

  private PentahoWebServiceSupport() {
  }

  static WSServletDelegate createDelegate( ApplicationContext appContext, ServletContext servletContext,
                                           ServletAdapterList adapters ) {
    PentahoWebServiceContainer container = new PentahoWebServiceContainer( servletContext );
    for ( PentahoWebServiceBinding binding : appContext.getBeansOfType( PentahoWebServiceBinding.class ).values() ) {
      ServletAdapter adapter = binding.create( adapters, container );
      container.addEndpoint( adapter );
    }
    return new WSServletDelegate( adapters, servletContext );
  }
}
