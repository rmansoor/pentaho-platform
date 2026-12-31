/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.platform.web;

import static org.junit.Assert.assertTrue;

import com.crosswalkdata.platform.security.web.jaxrs.csrf.CsrfTokenService;
import org.junit.Test;
import org.pentaho.platform.web.servlet.jersey.JAXRSApplication;

/**
 * The platform's REST application finds its resources by package. When a resource moves to a package the scan doesn't
 * cover, its address answers 404 (CWBA-1143: /api/csrf/token after helix-security-web moved to com.crosswalkdata).
 */
public class JaxrsScanTest {

  @Test
  public void theCsrfTokenResourceIsFound() {
    assertTrue( "/api/csrf/token must be served", new JAXRSApplication().getClasses().contains( CsrfTokenService.class ) );
  }
}
