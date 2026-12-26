/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.servlet;

import org.glassfish.jersey.media.multipart.MultiPartFeature;
import org.glassfish.jersey.server.ResourceConfig;
import org.junit.Test;
import org.springframework.context.ConfigurableApplicationContext;

import static org.junit.Assert.assertTrue;

/** The JAX-RS servlets register the multipart feature that the upload resources (@FormDataParam) depend on. */
public class MultiPartFeatureRegistrationTest {

  @Test
  public void serverServletRegistersMultiPartFeature() {
    JAXRSServlet servlet = new JAXRSServlet() {
      @Override protected ConfigurableApplicationContext getContext() {
        return null;
      }
    };
    ResourceConfig config = new ResourceConfig();
    servlet.configure( config );
    assertTrue( config.isRegistered( MultiPartFeature.class ) );
  }

  @Test
  public void pluginServletRegistersMultiPartFeature() {
    JAXRSPluginServlet servlet = new JAXRSPluginServlet() {
      @Override protected ConfigurableApplicationContext getContext() {
        return null;
      }
    };
    ResourceConfig config = new ResourceConfig();
    servlet.configure( config );
    assertTrue( config.isRegistered( MultiPartFeature.class ) );
  }
}
