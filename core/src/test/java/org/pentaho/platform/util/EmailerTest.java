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



package org.pentaho.platform.util;

import com.crosswalkdata.platform.email.EmailBrand;
import com.crosswalkdata.platform.email.EmailBrandTest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.pentaho.platform.api.email.IEmailConfiguration;
import org.pentaho.platform.api.email.IEmailService;

import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.io.ByteArrayInputStream;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;

public class EmailerTest {

  private Emailer emailer;

  private String eml = "Tue, 21 Jun 2016 10:04:51 +0300 (MSK)\n"
          + "Message-ID: <822898890.3.1466492684668.JavaMail.test@test>\n"
          + "MIME-Version: 1.0\n"
          + "Content-Type: multipart/related; \n"
          + "\tboundary=\"----=_Part_2_299015846.1466492684508\"\n"
          + "From: \"test@test.com\" <test@test.com>\n"
          + "To: test@test.com\n"
          + "Subject: Test.\n"
          + "X-Mailer: smtpsend\n"
          + "Date: Tue, 21 Jun 2016 10:04:44 +0300 (MSK)\n"
          + "\n"
          + "------=_Part_2_299015846.1466492684508\n"
          + "Content-Type: text/html; charset=UTF-8\n"
          + "Content-Transfer-Encoding: 7bit\n"
          + "\n"
          + "<!DOCTYPE html\n"
          + "     PUBLIC \"-//W3C//DTD XHTML 1.0 Transitional//EN\"\n"
          + "     \"http://www.w3.org/TR/xhtml1/DTD/xhtml1-transitional.dtd\">\n"
          + "<html><h1>Shiny test string<h1><html/>\n"
          + "------=_Part_2_299015846.1466492684508--";

  @Before
  public void setUp() {
    emailer = new Emailer();

    MockMail.clear();
  }

  @After
  public void tearDown() {
    EmailBrand.setProvider( null );
  }

  private static IEmailService mailSettings( String fromName ) {
    IEmailService service = Mockito.mock( IEmailService.class );
    IEmailConfiguration config = Mockito.mock( IEmailConfiguration.class );
    Mockito.when( service.getEmailConfig() ).thenReturn( config );
    Mockito.when( config.getSmtpHost() ).thenReturn( "smtp.example.com" );
    Mockito.when( config.getSmtpPort() ).thenReturn( 25 );
    Mockito.when( config.getSmtpProtocol() ).thenReturn( "smtp" );
    Mockito.when( config.getDefaultFrom() ).thenReturn( "reports@example.com" );
    Mockito.when( config.getAuthMechanism() ).thenReturn( "basic" );
    Mockito.when( config.getFromName() ).thenReturn( fromName );
    return service;
  }

  /** CWBA-1486: no sender name in Administration › Mail: Helix without a brand, the brand's name with one. */
  @Test
  public void theSenderNameDefaultsToTheBrand() {
    EmailBrand.setProvider( EmailBrandTest.brand( null, null, null ) );
    Emailer plain = new Emailer( mailSettings( "" ) );
    assertTrue( plain.setup() );
    assertEquals( "Helix", plain.getProperties().getProperty( "mail.from.name" ) );

    EmailBrand.setProvider( EmailBrandTest.brand( "Lakeside Health Insights", null, null ) );
    Emailer branded = new Emailer( mailSettings( null ) );
    assertTrue( branded.setup() );
    assertEquals( "Lakeside Health Insights", branded.getProperties().getProperty( "mail.from.name" ) );

    Emailer configured = new Emailer( mailSettings( "Finance Team" ) );
    assertTrue( configured.setup() );
    assertEquals( "Finance Team", configured.getProperties().getProperty( "mail.from.name" ) );
  }

  /** CWBA-1486: a sent e-mail has the brand's sender name and its footer line under the text. */
  @Test
  public void aSentEmailHasTheBrandSenderAndFooter() throws Exception {
    EmailBrand.setProvider( EmailBrandTest.brand( "Acme Analytics", "Acme Reports", "Sent by Acme Analytics." ) );
    IEmailService service = mailSettings( "" );
    Emailer mail = new Emailer( service );
    assertTrue( mail.setup() );
    mail.setTo( "someone@example.com" );
    mail.setSubject( "Weekly sales" );
    mail.setBody( "Report attached." );
    assertTrue( mail.send() );
    ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass( MimeMessage.class );
    Mockito.verify( service ).sendEmail( Mockito.any(), sent.capture() );
    MimeMessage msg = sent.getValue();
    msg.saveChanges();
    assertEquals( "Acme Reports", ( (InternetAddress) msg.getFrom()[ 0 ] ).getPersonal() );
    assertEquals( "reports@example.com", ( (InternetAddress) msg.getFrom()[ 0 ] ).getAddress() );
    String text = (String) ( (MimeMultipart) msg.getContent() ).getBodyPart( 0 ).getContent();
    assertEquals( "Report attached.\n\n-- \nSent by Acme Analytics.", text );
  }

  @Test
  public void setTo_NullTest() {
    emailer.setTo( null );
    assertNull( emailer.getProperties().getProperty( "to" ) );
  }

  @Test
  public void setTo_ValidTest() {
    emailer.setTo( "to@domain.com" );
    assertEquals( "to@domain.com", emailer.getProperties().getProperty( "to" ) );
  }

  @Test
  public void setTo_ReplaceToCommaTest() {
    emailer.setTo( "to@domain.com; another_to@domain.com" );
    assertEquals( "to@domain.com, another_to@domain.com", emailer.getProperties().getProperty( "to" ) );
  }

  @Test
  public void setCc_NullTest() {
    emailer.setCc( null );
    assertNull( emailer.getProperties().getProperty( "cc" ) );
  }

  @Test
  public void setCc_Test() {
    emailer.setCc( "cc@domain.com" );
    assertEquals( "cc@domain.com", emailer.getProperties().getProperty( "cc" ) );
  }

  @Test
  public void setCc_ReplaceToCommaTest() {
    emailer.setCc( "cc@domain.com; another_cc@domain.com" );
    assertEquals( "cc@domain.com, another_cc@domain.com", emailer.getProperties().getProperty( "cc" ) );
  }

  @Test
  public void setBcc_NullTest() {
    emailer.setBcc( null );
    assertNull( emailer.getProperties().getProperty( "bcc" ) );
  }

  @Test
  public void setBcc_ValidTest() {
    emailer.setBcc( "bcc@domain.com" );
    assertEquals( "bcc@domain.com", emailer.getProperties().getProperty( "bcc" ) );
  }

  @Test
  public void setBcc_ReplaceToCommaTest() {
    emailer.setBcc( "bcc@domain.com; another_bcc@domain.com" );
    assertEquals( "bcc@domain.com, another_bcc@domain.com", emailer.getProperties().getProperty( "bcc" ) );
  }

  @Test
  public void testEmbeddedHtmlNoBody() throws Exception {
    IEmailService emailService = Mockito.mock( IEmailService.class );
    emailer = new Emailer( emailService );
    emailer.setTo( "tets@test.email.com" );
    emailer.setFrom( "tets@test.email.com" );
    emailer.setSubject( "Test" );
    emailer.setAttachmentMimeType( "mime-message/text/html" );
    try ( ByteArrayInputStream stream = new ByteArrayInputStream( eml.getBytes() ) ) {
      emailer.setAttachment( stream );
    }
    emailer.send();
    Mockito.verify( emailService, Mockito.times( 1 ) ).sendEmail( Mockito.any( Session.class ),
            Mockito.any( MimeMessage.class ) );
  }

  @Test
  public void testEmbeddedHtmlBody() throws Exception {
    IEmailService emailService = Mockito.mock( IEmailService.class );
    emailer = new Emailer( emailService );
    emailer.setTo( "tets@test.email.com" );
    emailer.setFrom( "tets@test.email.com" );
    emailer.setSubject( "Test" );
    final String body = UUID.randomUUID().toString();
    emailer.setBody( body );
    emailer.setAttachmentMimeType( "mime-message/text/html" );
    try ( ByteArrayInputStream stream = new ByteArrayInputStream( eml.getBytes() ) ) {
      emailer.setAttachment( stream );
    }
    emailer.send();
    Mockito.verify( emailService, Mockito.times( 1 ) ).sendEmail( Mockito.any( Session.class ),
            Mockito.any( MimeMessage.class ) );

  }

  @Test
  public void testEmbeddedHtmlBodyWithoutAttachment() throws Exception {
    IEmailService emailService = Mockito.mock( IEmailService.class );
    emailer = new Emailer( emailService );
    emailer.setTo( "tets@test.email.com" );
    emailer.setFrom( "tets@test.email.com" );
    emailer.setSubject( "Test" );
    final String body = UUID.randomUUID().toString();
    emailer.setBody( body );
    emailer.send();
    Mockito.verify( emailService, Mockito.times( 1 ) ).sendEmail( Mockito.any( Session.class ),
            Mockito.any( MimeMessage.class ) );
  }

  @Test
  public void testEmbeddedHtmlBodyWithAttachment() throws Exception {
    IEmailService emailService = Mockito.mock( IEmailService.class );
    emailer = new Emailer( emailService );
    emailer.setTo( "tets@test.email.com" );
    emailer.setFrom( "tets@test.email.com" );
    emailer.setSubject( "Test" );
    final String body = UUID.randomUUID().toString();
    emailer.setBody( body );
    emailer.setAttachmentMimeType( "text/html" );
    try ( ByteArrayInputStream stream = new ByteArrayInputStream( eml.getBytes() ) ) {
      emailer.setAttachment( stream );
      emailer.setAttachmentName( "email-file" );
    }
    emailer.send();
    Mockito.verify( emailService, Mockito.times( 1 ) ).sendEmail( Mockito.any( Session.class ),
            Mockito.any( MimeMessage.class ) );
  }

  @Test
  public void testGetSmtpSessionOAuth2() {
    emailer.setSmtpHost( "smtp.outlook.com" );
    emailer.setSmtpPort( 587 );
    emailer.setTransportProtocol( "SMTP" );
    emailer.setStartTLS( true );
    emailer.setUseSSL( true );
    emailer.setQuitWait( false );
    emailer.setFromName( "test@pentaho.com" );
    emailer.setUseAuthentication( true );
    emailer.setAuthMechanism( "XOAUTH2" );
    assertEquals( "587", emailer.getSmtpSession( true ).getProperty( "mail.smtp.port" ) );
  }

  @Test
  public void testSend() {
    IEmailService emailService = Mockito.mock( IEmailService.class );
    emailer = new Emailer( emailService );
    emailer.setSmtpHost( "smtp.outlook.com" );
    emailer.setSmtpPort( 587 );
    emailer.setTransportProtocol( "SMTP" );
    emailer.setStartTLS( true );
    emailer.setUseSSL( true );
    emailer.setQuitWait( false );
    emailer.setFromName( "test@pentaho.com" );
    emailer.setUseAuthentication( true );
    emailer.setAuthMechanism( "basic" );
    emailer.getSmtpSession( true );
    emailer.setTo( "tets@test.email.com" );
    emailer.setFrom( "tets@test.email.com" );
    emailer.setSubject( "Test" );
    final String body = UUID.randomUUID().toString();
    emailer.setBody( body );
    EncryptedPasswordAuthenticator encryptedPasswordAuthenticator = Mockito.mock( EncryptedPasswordAuthenticator.class );
    emailer.setAuthenticator( encryptedPasswordAuthenticator );
    assertEquals( true, emailer.send() );
  }

  @Test
  public void testSetup_IEmailService() {
    // SETUP
    IEmailService mockEmailService = Mockito.mock( IEmailService.class );
    IEmailConfiguration mockEmailConfiguration = Mockito.mock( IEmailConfiguration.class );
    Mockito.when( mockEmailService.getEmailConfig() ).thenReturn( mockEmailConfiguration );
    Mockito.when( mockEmailConfiguration.getSmtpHost() ).thenReturn( "smtp.com" );
    Mockito.when( mockEmailConfiguration.getSmtpPort() ).thenReturn( 25 );
    Mockito.when( mockEmailConfiguration.getSmtpProtocol() ).thenReturn( "smtp" );
    Mockito.when( mockEmailConfiguration.isUseStartTls() ).thenReturn( true );
    Mockito.when( mockEmailConfiguration.isUseSsl() ).thenReturn( true );
    Mockito.when( mockEmailConfiguration.isSmtpQuitWait() ).thenReturn( true );
    Mockito.when( mockEmailConfiguration.getDefaultFrom() ).thenReturn( "test@pentaho.com" );
    Mockito.when( mockEmailConfiguration.getAuthMechanism() ).thenReturn( "basic" );
    Mockito.when( mockEmailConfiguration.getFromName() ).thenReturn( "" );
    Mockito.when( mockEmailConfiguration.isDebug() ).thenReturn( true );
    Mockito.when( mockEmailConfiguration.isAuthenticate() ).thenReturn( true );
    Mockito.when( mockEmailConfiguration.getUserId() ).thenReturn( "test@pentaho.com" );
    Mockito.when( mockEmailConfiguration.getPassword() ).thenReturn( "password" );

    Emailer testInstance = new Emailer( mockEmailService );
    assertTrue( testInstance.setup() );
  }

  @Test
  public void testSetup_IEmailService_Fail() {
    // SETUP
    IEmailService mockEmailService = Mockito.mock( IEmailService.class );
    Emailer testInstance = new Emailer( mockEmailService );
    assertFalse( testInstance.setup() ); // will throw exception
  }


  @Test
  public void theMessageAboveAnHtmlReportIsText() {
    assertEquals( "", Emailer.messageAsHtml( null ) );
    assertEquals( "Weekly sales<br/><br/>Totals: 3 &lt; 5 &amp; &quot;up&quot;",
      Emailer.messageAsHtml( "Weekly sales\n\nTotals: 3 < 5 & \"up\"" ) );
    assertEquals( "a<br/>b<br/>c", Emailer.messageAsHtml( "a\r\nb\rc" ) );
    assertEquals( "&lt;b&gt;x&lt;/b&gt;", Emailer.messageAsHtml( "<b>x</b>" ) );
  }
}
