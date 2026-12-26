/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.servlet;

import com.sun.xml.ws.api.BindingID;
import com.sun.xml.ws.api.WSBinding;
import com.sun.xml.ws.api.server.Container;
import com.sun.xml.ws.api.server.InstanceResolver;
import com.sun.xml.ws.api.server.WSEndpoint;
import com.sun.xml.ws.server.EndpointFactory;
import com.sun.xml.ws.transport.http.servlet.ServletAdapter;
import com.sun.xml.ws.transport.http.servlet.ServletAdapterList;

import javax.xml.namespace.QName;

/**
 * Maps a URL to a JAX-WS service implementation. Declare one of these as a plain Spring bean per endpoint, with the
 * implementation as the {@code service} property, so Spring creates and injects the implementation. The servlets
 * {@link PentahoWSSpringServlet} and {@link PentahoPluginWSSpringServlet} collect these beans and publish each one
 * through Metro's servlet transport.
 */
public class PentahoWebServiceBinding {

  private String url;
  private Object service;

  public PentahoWebServiceBinding() {
  }

  public PentahoWebServiceBinding( String url, Object service ) {
    this.url = url;
    this.service = service;
  }

  public String getUrl() {
    return url;
  }

  public void setUrl( String url ) {
    this.url = url;
  }

  public Object getService() {
    return service;
  }

  public void setService( Object service ) {
    this.service = service;
  }

  /**
   * Builds the Metro endpoint for the service and registers its adapter, mapped to {@link #getUrl()}.
   *
   * @param adapters  the list the adapter is added to
   * @param container the container the endpoint runs in
   * @return the new adapter
   */
  @SuppressWarnings( { "unchecked", "rawtypes" } )
  public ServletAdapter create( ServletAdapterList adapters, Container container ) {
    if ( url == null || service == null ) {
      throw new IllegalStateException( "A web service binding needs both a url and a service" );
    }
    Class implType = service.getClass();
    QName serviceName = EndpointFactory.getDefaultServiceName( implType );
    QName portName = EndpointFactory.getDefaultPortName( serviceName, implType );
    WSBinding binding = BindingID.parse( implType ).createBinding();
    WSEndpoint<?> endpoint = WSEndpoint.create( implType, true,
        InstanceResolver.createSingleton( service ).createInvoker(), serviceName, portName, container, binding,
        null, null, null, true );
    return adapters.createAdapter( url, url, endpoint );
  }
}
