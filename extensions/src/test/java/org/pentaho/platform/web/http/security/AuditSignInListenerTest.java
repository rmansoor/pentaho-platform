/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.security;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import com.crosswalkdata.platform.api.audit.AuditEvent;
import com.crosswalkdata.platform.api.audit.IAuditLog;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.authentication.event.InteractiveAuthenticationSuccessEvent;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

/** CWBA-1020: which sign-ins reach the audit trail, and what a refused one names. */
public class AuditSignInListenerTest {

  private MockedStatic<PentahoSystem> system;
  private IAuditLog log;
  private MockHttpServletRequest request;
  private AuditSignInListener listener;

  @Before
  public void setUp() {
    log = mock( IAuditLog.class );
    UserDetailsService users = mock( UserDetailsService.class );
    when( users.loadUserByUsername( anyString() ) ).thenAnswer( call -> {
      if ( "pat".equals( call.getArgument( 0 ) ) ) {
        return new User( "pat", "x", List.of( new SimpleGrantedAuthority( "Authenticated" ) ) );
      }
      throw new UsernameNotFoundException( "no" );
    } );
    system = mockStatic( PentahoSystem.class );
    system.when( () -> PentahoSystem.get( IAuditLog.class ) ).thenReturn( log );
    system.when( () -> PentahoSystem.get( UserDetailsService.class ) ).thenReturn( users );
    request = new MockHttpServletRequest( "POST", "/pentaho/j_spring_security_check" );
    request.setRemoteAddr( "10.1.2.3" );
    RequestContextHolder.setRequestAttributes( new ServletRequestAttributes( request ) );
    listener = new AuditSignInListener();
  }

  @After
  public void tearDown() {
    RequestContextHolder.resetRequestAttributes();
    system.close();
  }

  private UsernamePasswordAuthenticationToken signIn( String user, String password ) {
    UsernamePasswordAuthenticationToken token = new UsernamePasswordAuthenticationToken( user, password );
    token.setDetails( new WebAuthenticationDetails( request ) );
    return token;
  }

  private List<AuditEvent> recorded( int times ) {
    ArgumentCaptor<AuditEvent> events = ArgumentCaptor.forClass( AuditEvent.class );
    verify( log, times( times ) ).record( events.capture() );
    return events.getAllValues();
  }

  @Test
  public void aSignInIsRecordedOnceForTheSession() {
    request.getSession( true );
    listener.onApplicationEvent( new AuthenticationSuccessEvent( signIn( "pat", "secret" ) ) );
    listener.onApplicationEvent( new InteractiveAuthenticationSuccessEvent( signIn( "pat", "secret" ), getClass() ) );
    // a later request on the same session, credentials sent again
    MockHttpServletRequest next = new MockHttpServletRequest( "GET", "/pentaho/api/repo/files/tree" );
    next.setSession( request.getSession() );
    RequestContextHolder.setRequestAttributes( new ServletRequestAttributes( next ) );
    listener.onApplicationEvent( new AuthenticationSuccessEvent( signIn( "pat", "secret" ) ) );

    AuditEvent event = recorded( 1 ).get( 0 );
    assertEquals( AuditEvent.SIGN_IN, event.getType() );
    assertEquals( AuditEvent.Outcome.OK, event.getOutcome() );
    assertEquals( "pat", event.getActor() );
    assertEquals( "10.1.2.3", event.getClientIp() );
    assertEquals( "password", event.getDetail() );
  }

  /** CWBA-951: a provider's name with markup is not refused, only logged. */
  @Test
  public void aMarkupNameFromAProviderIsLoggedNotRefused() {
    assertNull( AuditSignInListener.markupWarning( "pat" ) );
    assertNull( AuditSignInListener.markupWarning( "first last@corp.com" ) );
    assertNull( AuditSignInListener.markupWarning( null ) );
    String warning = AuditSignInListener.markupWarning( "<b>x</b>\n2026 INFO forged" );
    assertTrue( warning, warning.endsWith( ": <b>x</b>?2026 INFO forged" ) );
  }

  @Test
  public void signInsWithoutASessionAreRecordedNowAndThen() {
    assertTrue( listener.sessionlessDue( "pat|10.1.2.3", 1_000 ) );
    assertFalse( listener.sessionlessDue( "pat|10.1.2.3", 1_000 + AuditSignInListener.SESSIONLESS_EVERY - 1 ) );
    assertTrue( listener.sessionlessDue( "pat|10.1.2.4", 2_000 ) );
    assertTrue( listener.sessionlessDue( "pat|10.1.2.3", 1_000 + AuditSignInListener.SESSIONLESS_EVERY ) );
  }

  @Test
  public void theRepositorysOwnLoginsAreNotSignIns() {
    // no request details: the repository logging in on a user's behalf
    listener.onApplicationEvent( new AuthenticationSuccessEvent(
      new UsernamePasswordAuthenticationToken( "pat", "secret" ) ) );
    // off a request: start-up, schedules
    RequestContextHolder.resetRequestAttributes();
    listener.onApplicationEvent( new AuthenticationSuccessEvent( signIn( "pat", "secret" ) ) );
    verify( log, never() ).record( any() );
  }

  @Test
  public void aRefusedSignInNamesOnlyAnExistingUser() {
    listener.onApplicationEvent( new AuthenticationFailureBadCredentialsEvent( signIn( "pat", "wrong" ),
      new BadCredentialsException( "bad" ) ) );
    // someone typed their password into the name field
    listener.onApplicationEvent( new AuthenticationFailureBadCredentialsEvent( signIn( "Hunter2!pw", "x" ),
      new BadCredentialsException( "bad" ) ) );

    List<AuditEvent> events = recorded( 2 );
    assertEquals( "pat", events.get( 0 ).getActor() );
    assertEquals( AuditEvent.Outcome.REFUSED, events.get( 0 ).getOutcome() );
    assertEquals( "wrong name or password", events.get( 0 ).getDetail() );
    AuditEvent unknown = events.get( 1 );
    assertEquals( AuditEvent.UNKNOWN_USER, unknown.getActor() );
    assertFalse( String.valueOf( unknown ).contains( "Hunter2" ) );
    assertFalse( String.valueOf( unknown.getTarget() ).contains( "Hunter2" ) );
    assertFalse( String.valueOf( unknown.getDetail() ).contains( "Hunter2" ) );
  }

  @Test
  public void anEmptyOrUncheckableNameIsUnknown() {
    assertEquals( AuditEvent.UNKNOWN_USER, AuditSignInListener.existingUserOrUnknown( null ) );
    assertEquals( AuditEvent.UNKNOWN_USER, AuditSignInListener.existingUserOrUnknown( " " ) );
    system.when( () -> PentahoSystem.get( UserDetailsService.class ) ).thenReturn( null );
    assertEquals( AuditEvent.UNKNOWN_USER, AuditSignInListener.existingUserOrUnknown( "pat" ) );
  }
}
