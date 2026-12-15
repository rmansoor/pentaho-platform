/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/



package org.pentaho.platform.web.http.api.resources;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mockito.Mockito;
import org.pentaho.platform.api.email.IEmailConfiguration;
import org.pentaho.platform.api.email.IEmailService;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.plugin.services.email.EmailConfiguration;
import org.pentaho.platform.plugin.services.email.EmailService;
import org.pentaho.test.platform.engine.core.MicroPlatform;

import jakarta.ws.rs.core.Response;
import java.io.File;

import static jakarta.ws.rs.core.Response.Status.OK;
import static jakarta.ws.rs.core.Response.Status.UNAUTHORIZED;
import static junit.framework.TestCase.assertEquals;
import static junit.framework.TestCase.assertNotNull;
import static junit.framework.TestCase.assertNull;
import static junit.framework.TestCase.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Class Description
 *
 * @author <a href="mailto:dkincade@pentaho.com">David M. Kincade</a>
 */
public class EmailResourceTest {
  private static EmailResource emailResource = null;
  private static File defaultConfigFile = null;
  private static IEmailService mockEmailService;
  private static IAuthorizationPolicy mockAuthorizationPolicy;
  private static MicroPlatform mp;


  @BeforeClass
  public static void setUpClass() throws Exception {
    mp = new MicroPlatform();

    mockAuthorizationPolicy = Mockito.mock( IAuthorizationPolicy.class );
    when( mockAuthorizationPolicy.isAllowed( anyString() ) ).thenReturn( true );
    when( mockAuthorizationPolicy.getAllowedActions( anyString() ) ).thenReturn(  null );

    mockEmailService = Mockito.mock( IEmailService.class );
    mp.defineInstance( IAuthorizationPolicy.class, mockAuthorizationPolicy );
    mp.defineInstance( IEmailService.class, mockEmailService );
    mp.start();
    // Setup the temp email config file
    defaultConfigFile = File.createTempFile( "email_config_", ".xml" );
    emailResource = new EmailResource( new EmailService( defaultConfigFile ) ); // class under test
  }

  @AfterClass
  public static void tearDownClass() throws Exception {
    mp.stop();
  }

  @Test
  public void testConstructor_IEmailService() throws Exception {

    try {
      new EmailResource( null );
      fail( "Exception should be thrown when a null EmailService is provided" );
    } catch ( IllegalArgumentException success ) {
      //ignore
    }
  }


  @Test
  public void testSendEmailTest_Entity_SUCCESS() throws Exception {
    when( mockAuthorizationPolicy.isAllowed( anyString() ) ).thenReturn( true );
    mockEmailService = Mockito.mock( IEmailService.class );
    when( mockEmailService.sendEmailTest( any( IEmailConfiguration.class ) ) )
            .thenReturn( EmailService.TEST_EMAIL_SUCCESS );

    emailResource = new EmailResource( mockEmailService );

    Response ret = emailResource.sendEmailTest( new EmailConfiguration() );
    assertEquals( OK.getStatusCode(), ret.getStatus() );
    assertEquals( EmailService.TEST_EMAIL_SUCCESS, ret.getEntity().toString() );
  }

  @Test
  public void testSendEmailTest_Entity_FAIL() throws Exception {
    when( mockAuthorizationPolicy.isAllowed( anyString() ) ).thenReturn( true );
    mockEmailService = Mockito.mock( IEmailService.class );
    when( mockEmailService.sendEmailTest( any( IEmailConfiguration.class ) ) )
            .thenReturn( EmailService.TEST_EMAIL_FAIL );

    emailResource = new EmailResource( mockEmailService );

    Response ret = emailResource.sendEmailTest( new EmailConfiguration() );
    assertEquals( OK.getStatusCode(), ret.getStatus() );
    assertEquals( EmailService.TEST_EMAIL_FAIL, ret.getEntity().toString() );
  }

  @Test
  public void testSendEmailTest_notAuthorized() throws Exception {
    when( mockAuthorizationPolicy.isAllowed( anyString() ) ).thenReturn( false ); // deny code to get to EmailService

    emailResource = new EmailResource( mockEmailService );

    Response ret = emailResource.sendEmailTest( new EmailConfiguration() );
    assertEquals( UNAUTHORIZED.getStatusCode(), ret.getStatus() );
  }

  @Test
  public void testSetEmailConfig() {
    when( mockAuthorizationPolicy.isAllowed( anyString() ) ).thenReturn( true );
    mockEmailService = Mockito.mock( IEmailService.class );

    emailResource = new EmailResource( mockEmailService );

    Response ret = emailResource.setEmailConfig( new EmailConfiguration() );
    assertEquals( OK.getStatusCode(), ret.getStatus() );
  }

  @Test
  public void testSetEmailConfig_notAuthorized() {
    when( mockAuthorizationPolicy.isAllowed( anyString() ) ).thenReturn( false ); // deny code to get to EmailService

    emailResource = new EmailResource( mockEmailService );

    Response ret = emailResource.setEmailConfig( new EmailConfiguration() );
    assertEquals( UNAUTHORIZED.getStatusCode(), ret.getStatus() );
  }

  @Test
  public void testGetEmailConfig() {
    when( mockAuthorizationPolicy.isAllowed( anyString() ) ).thenReturn( true );
    mockEmailService = Mockito.mock( IEmailService.class );

    emailResource = new EmailResource( mockEmailService );

    IEmailConfiguration emailConfiguration  = emailResource.getEmailConfig( );
    assertNull( emailConfiguration );
  }

  @Test
  public void testGetEmailConfig_notAuthorized() {
    when( mockAuthorizationPolicy.isAllowed( anyString() ) ).thenReturn( false ); // deny code to get to EmailService

    emailResource = new EmailResource( mockEmailService );

    IEmailConfiguration emailConfig = emailResource.getEmailConfig( );
    assertNotNull( emailConfig );
  }

  @Test
  public void testSecretsAreWriteOnly() throws Exception {
    when( mockAuthorizationPolicy.isAllowed( anyString() ) ).thenReturn( true );
    // The service keeps what it is given, as the XML file would, and hands back a copy each time.
    final EmailConfiguration[] stored = { new EmailConfiguration() };
    IEmailService service = Mockito.mock( IEmailService.class );
    Mockito.doAnswer( inv -> {
      stored[0] = copy( inv.getArgument( 0 ) );
      return null;
    } ).when( service ).setEmailConfig( any( IEmailConfiguration.class ) );
    when( service.getEmailConfig() ).thenAnswer( inv -> copy( stored[0] ) );
    EmailResource resource = new EmailResource( service );

    EmailConfiguration config = new EmailConfiguration();
    config.setSmtpHost( "smtp.example.test" );
    config.setSmtpPort( 25 );
    config.setDefaultFrom( "reports@example.test" );
    config.setPassword( "s3cret" );
    config.setClientSecret( "client-secret" );
    assertEquals( OK.getStatusCode(), resource.setEmailConfig( config ).getStatus() );

    // Read back: the secrets are never sent, only that they are saved.
    IEmailConfiguration read = resource.getEmailConfig();
    assertEquals( EmailResource.SAVED_SECRET, read.getPassword() );
    assertEquals( EmailResource.SAVED_SECRET, read.getClientSecret() );
    assertEquals( "smtp.example.test", read.getSmtpHost() );

    // Saving what was read, to the same server, keeps the saved secrets.
    EmailConfiguration again = copy( config );
    again.setFromName( "Reports" );
    again.setPassword( EmailResource.SAVED_SECRET );
    again.setClientSecret( EmailResource.SAVED_SECRET );
    assertEquals( OK.getStatusCode(), resource.setEmailConfig( again ).getStatus() );
    assertEquals( "s3cret", service.getEmailConfig().getPassword() );
    assertEquals( "client-secret", service.getEmailConfig().getClientSecret() );

    // Pointed at another server, a saved secret isn't sent: save and test both refuse until it is typed again.
    EmailConfiguration moved = copy( again );
    moved.setSmtpHost( "smtp.elsewhere.test" );
    moved.setPassword( EmailResource.SAVED_SECRET );
    Response refused = resource.setEmailConfig( moved );
    assertEquals( 400, refused.getStatus() );
    assertEquals( EmailResource.SECRET_MOVED, refused.getEntity() );
    assertEquals( "smtp.example.test", service.getEmailConfig().getSmtpHost() );
    assertEquals( 400, resource.sendEmailTest( moved ).getStatus() );
    Mockito.verify( service, Mockito.never() ).sendEmailTest( any( IEmailConfiguration.class ) );

    // A new port or user name counts as somewhere else too.
    EmailConfiguration port = copy( again );
    port.setSmtpPort( 2525 );
    port.setPassword( EmailResource.SAVED_SECRET );
    assertEquals( 400, resource.setEmailConfig( port ).getStatus() );

    // A new value replaces it, wherever it goes; an empty one clears it.
    moved.setPassword( "n3w" );
    moved.setClientSecret( "" );
    assertEquals( OK.getStatusCode(), resource.setEmailConfig( moved ).getStatus() );
    assertEquals( "n3w", service.getEmailConfig().getPassword() );
    assertEquals( "", service.getEmailConfig().getClientSecret() == null ? "" : service.getEmailConfig().getClientSecret() );
  }

  private static EmailConfiguration copy( final IEmailConfiguration c ) {
    EmailConfiguration out = new EmailConfiguration();
    out.setSmtpHost( c.getSmtpHost() );
    out.setSmtpPort( c.getSmtpPort() );
    out.setDefaultFrom( c.getDefaultFrom() );
    out.setPassword( c.getPassword() );
    out.setClientSecret( c.getClientSecret() );
    out.setRefreshToken( c.getRefreshToken() );
    out.setAuthorizationCode( c.getAuthorizationCode() );
    out.setSmtpProtocol( c.getSmtpProtocol() );
    out.setUseSsl( c.isUseSsl() );
    out.setUseStartTls( c.isUseStartTls() );
    out.setUserId( c.getUserId() );
    out.setAuthMechanism( c.getAuthMechanism() );
    out.setTokenUrl( c.getTokenUrl() );
    out.setClientId( c.getClientId() );
    out.setFromName( c.getFromName() );
    return out;
  }
}
