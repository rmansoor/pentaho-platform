/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */
package org.pentaho.platform.util;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class ActionUtilFailureEmailTest {

  private MockedStatic<PentahoSystem> system;
  private final List<RecordingEmailer> emailers = new ArrayList<>();
  private boolean configured;
  private boolean failOnSend;

  /** Records what ActionUtil sets; never talks to a mail server. */
  private class RecordingEmailer extends Emailer {
    String to;
    String cc;
    String bcc;
    String subject;
    String body;
    boolean sent;

    RecordingEmailer() {
      super( null );
    }

    @Override public boolean setup() {
      return configured;
    }

    @Override public void setTo( String v ) {
      to = v;
    }

    @Override public void setCc( String v ) {
      cc = v;
    }

    @Override public void setBcc( String v ) {
      bcc = v;
    }

    @Override public void setSubject( String v ) {
      subject = v;
    }

    @Override public void setBody( String v ) {
      body = v;
    }

    @Override public boolean send() {
      if ( failOnSend ) {
        throw new IllegalStateException( "smtp down" );
      }
      sent = true;
      return true;
    }
  }
  private File dir;

  @Before
  public void setUp() throws Exception {
    configured = true;
    dir = Files.createTempDirectory( "failmail" ).toFile();
    new File( dir, "system" ).mkdirs();
    ActionUtil.resetFailureEmailAdminCache();
    system = Mockito.mockStatic( PentahoSystem.class );
    system.when( () -> PentahoSystem.getSystemSetting( "scheduler.failure.email.enabled", "false" ) )
      .thenReturn( "true" );
    IApplicationContext ctx = mock( IApplicationContext.class );
    when( ctx.getSolutionPath( anyString() ) ).thenAnswer( i -> new File( dir, i.getArgument( 0 ) ).getPath() );
    system.when( PentahoSystem::getApplicationContext ).thenReturn( ctx );
    ActionUtil.failureEmailerFactory = () -> {
      RecordingEmailer e = new RecordingEmailer();
      emailers.add( e );
      return e;
    };
  }

  @After
  public void tearDown() {
    ActionUtil.failureEmailerFactory = Emailer::new;
    system.close();
    ActionUtil.resetFailureEmailAdminCache();
  }

  private RecordingEmailer sent() {
    assertEquals( 1, emailers.size() );
    return emailers.get( 0 );
  }

  private void admin( String content ) throws Exception {
    Files.write( new File( dir, "system/scheduler_failure_email.properties" ).toPath(), content.getBytes( "UTF-8" ) );
  }

  private Map<String, Object> params( String... kv ) {
    Map<String, Object> m = new HashMap<>();
    for ( int i = 0; i < kv.length; i += 2 ) {
      m.put( kv[ i ], kv[ i + 1 ] );
    }
    return m;
  }

  @Test
  public void switchOffSendsNothing() {
    system.when( () -> PentahoSystem.getSystemSetting( "scheduler.failure.email.enabled", "false" ) )
      .thenReturn( "false" );
    ActionUtil.sendFailureEmail( params( ActionUtil.SCH_EMAIL_TO, "a@x.com" ), null );
    assertEquals( 0, emailers.size() );
  }

  @Test
  public void nullParamsSendsNothing() {
    ActionUtil.sendFailureEmail( null, null );
    assertEquals( 0, emailers.size() );
  }

  @Test
  public void scheduleRecipientsOnly() {
    ActionUtil.sendFailureEmail( params( ActionUtil.SCH_EMAIL_TO, "a@x.com", ActionUtil.SCH_EMAIL_CC, "c@x.com" ),
      null );
    RecordingEmailer e = sent();
    assertEquals( "a@x.com", e.to );
    assertEquals( "c@x.com", e.cc );
    assertEquals( "", e.bcc );
    assertTrue( e.sent );
  }

  @Test
  public void adminRecipientsOnly() throws Exception {
    admin( "ADMIN_TO=boss@x.com\nADMIN_BCC=audit@x.com" );
    ActionUtil.sendFailureEmail( new HashMap<>(), null );
    RecordingEmailer e = sent();
    assertEquals( "boss@x.com", e.to );
    assertEquals( "", e.cc );
    assertEquals( "audit@x.com", e.bcc );
    assertTrue( e.sent );
  }

  @Test
  public void mergedInOrderAndInvalidAdminDropped() throws Exception {
    admin( "ADMIN_TO=boss@x.com, not an address ,ops@x.com\nADMIN_CC=bad@@x" );
    ActionUtil.sendFailureEmail( params( ActionUtil.SCH_EMAIL_TO, "a@x.com" ), null );
    RecordingEmailer e = sent();
    assertEquals( "a@x.com,boss@x.com,ops@x.com", e.to );
    assertEquals( "", e.cc );
  }

  @Test
  public void noRecipientsSendsNothing() {
    ActionUtil.sendFailureEmail( new HashMap<>(), null );
    assertFalse( sent().sent );
  }

  @Test
  public void subjectWithAndWithoutName() {
    ActionUtil.sendFailureEmail( params( ActionUtil.SCH_EMAIL_TO, "a@x.com", "jobName", "  Nightly " ), null );
    assertEquals( "Schedule 'Nightly' failed", emailers.get( 0 ).subject );
    ActionUtil.sendFailureEmail( params( ActionUtil.SCH_EMAIL_TO, "a@x.com" ), null );
    assertEquals( "Schedule failed", emailers.get( 1 ).subject );
  }

  @Test
  public void bodyVariants() {
    ActionUtil.sendFailureEmail( params( ActionUtil.SCH_EMAIL_TO, "a@x.com" ), null );
    assertEquals( "The scheduled job failed.", emailers.get( 0 ).body );
    ActionUtil.sendFailureEmail( params( ActionUtil.SCH_EMAIL_TO, "a@x.com", ActionUtil.SCH_EMAIL_MESSAGE, "Hello" ),
      new RuntimeException( "boom" ) );
    assertEquals( "Hello\n\nThe scheduled job failed.\nCause: boom", emailers.get( 1 ).body );
    ActionUtil.sendFailureEmail( params( ActionUtil.SCH_EMAIL_TO, "a@x.com", ActionUtil.SCH_EMAIL_MESSAGE, "  " ),
      new RuntimeException( null, new IllegalStateException( "inner" ) ) );
    assertEquals( "The scheduled job failed.\nCause: inner", emailers.get( 2 ).body );
  }

  @Test
  public void emailerNotConfigured() {
    configured = false;
    ActionUtil.sendFailureEmail( params( ActionUtil.SCH_EMAIL_TO, "a@x.com" ), null );
    assertFalse( sent().sent );
  }

  @Test
  public void sendFailureDoesNotThrow() {
    failOnSend = true;
    ActionUtil.sendFailureEmail( params( ActionUtil.SCH_EMAIL_TO, "a@x.com" ), null );
  }
}
