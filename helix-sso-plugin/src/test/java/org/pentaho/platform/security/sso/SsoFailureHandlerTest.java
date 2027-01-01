/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import com.crosswalkdata.platform.api.audit.AuditEvent;
import com.crosswalkdata.platform.api.audit.IAuditLog;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Where a refused single sign-on goes, and what the audit says of it (CWBA-1020, CWBA-1389). */
public class SsoFailureHandlerTest {

  private final IAuditLog log = Mockito.mock( IAuditLog.class );
  private MockedStatic<PentahoSystem> system;

  @Before
  public void setUp() {
    system = Mockito.mockStatic( PentahoSystem.class );
    system.when( () -> PentahoSystem.get( IAuditLog.class ) ).thenReturn( log );
  }

  @After
  public void tearDown() {
    system.close();
  }

  private AuditEvent fail( Exception e, String expectedRedirect ) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/pentaho/login/oauth2/code/kc" );
    request.setContextPath( "/pentaho" );
    request.setRemoteAddr( "10.0.0.7" );
    MockHttpServletResponse response = new MockHttpServletResponse();
    new SsoFailureHandler().onAuthenticationFailure( request, response, (org.springframework.security.core.AuthenticationException) e );
    assertEquals( expectedRedirect, response.getRedirectedUrl() );
    ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass( AuditEvent.class );
    Mockito.verify( log ).record( event.capture() );
    assertEquals( AuditEvent.SIGN_IN, event.getValue().getType() );
    assertEquals( AuditEvent.Outcome.REFUSED, event.getValue().getOutcome() );
    assertEquals( "10.0.0.7", event.getValue().getClientIp() );
    return event.getValue();
  }

  @Test
  public void someoneWithNoMappedGroupIsToldToAskForOneAndNamedInTheAudit() throws Exception {
    AuditEvent e = fail( new HelixOidcUserService.NoMappedGroup( "uma", "kc" ), "/pentaho/Login?sso_error=no_role" );
    assertEquals( "uma", e.getActor() );
    assertEquals( "single sign-on refused: no mapped group (provider kc)", e.getDetail() );
  }

  @Test
  public void anyOtherRefusalNamesNoOne() throws Exception {
    AuditEvent e = fail( new OAuth2AuthenticationException( new OAuth2Error( HelixOidcUserService.RESERVED_USER_NAME ) ),
      "/pentaho/Login?sso_error=refused" );
    assertEquals( AuditEvent.UNKNOWN_USER, e.getActor() );
    assertTrue( e.getDetail(), e.getDetail().equals( "single sign-on refused" ) );
  }
}
