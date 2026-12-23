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



package org.pentaho.platform.web.http.context;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.api.util.IVersionHelper;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.util.messages.LocaleHelper;
import org.pentaho.test.platform.engine.core.SimpleObjectFactory;

import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Created by rfellows on 10/28/15.
 */
@RunWith( MockitoJUnitRunner.class )
public class SolutionContextListenerTest {

  SolutionContextListener solutionContextListener;

  @Mock ServletContextEvent contextEvent;
  @Mock ServletContext context;
  @Mock ISystemConfig systemConfig;
  @Mock SimpleObjectFactory objectFactory;

  @Before
  public void setUp() throws Exception {
    solutionContextListener = new SolutionContextListener();
    when( contextEvent.getServletContext() ).thenReturn( context );
    PentahoSystem.registerObject( systemConfig );
  }

  @After
  public void tearDown() throws Exception {
    PentahoSystem.clearObjectFactory();
  }

  @Test( expected = RuntimeException.class )
  public void testContextInitialized_invalidSolutionPath() throws Exception {
    when( systemConfig.getProperty( nullable( String.class ) ) ).thenReturn( null );

    File tempFile = File.createTempFile( "SolutionContextListenerTest", ".tmp" );
    tempFile.deleteOnExit();

    when( context.getRealPath( "" ) ).thenReturn( tempFile.getParent() );

    solutionContextListener.contextInitialized( contextEvent );
  }

  @Test
  public void testContextInitialized() throws Exception {

    when( systemConfig.getProperty( "server.encoding" ) ).thenReturn( "UTF-8" );
    when( systemConfig.getProperty( "server.text-direction" ) ).thenReturn( "leftToRight" );

    when( systemConfig.getProperty( "server.locale-language" ) ).thenReturn( "en" );
    when( systemConfig.getProperty( "server.locale-country" ) ).thenReturn( "CA" );

    when( systemConfig.getProperty( "server.param 1" ) ).thenReturn( "value 1" );

    when( systemConfig.getProperty( "server.pentahoObjectFactory" ) ).thenReturn( objectFactory.getClass().getName() );

    Path temp = Files.createTempDirectory( "temp" );
    File penSolution = new File( temp.toFile(), "pentaho-solutions/SolutionContextListenerTest.tmp" );
    penSolution.mkdirs();
    penSolution.deleteOnExit();
    when( context.getRealPath( "" ) ).thenReturn( temp.toString() );
    temp.toFile().deleteOnExit();

    List<String> paramNames = new ArrayList<>();
    paramNames.add( "param 1" );

    when( context.getInitParameterNames() ).thenReturn( Collections.enumeration( paramNames ) );

    solutionContextListener.contextInitialized( contextEvent );
    assertEquals( "en_CA", LocaleHelper.getLocale().toString() );
    // CWBA-759: the start is over, either way; work waiting for it goes on
    org.pentaho.platform.api.engine.IServerStatusProvider.ServerStatus status =
      org.pentaho.platform.api.engine.IServerStatusProvider.LOCATOR.getProvider().getStatus();
    assertTrue( status.toString(), status == org.pentaho.platform.api.engine.IServerStatusProvider.ServerStatus.STARTED
      || status == org.pentaho.platform.api.engine.IServerStatusProvider.ServerStatus.ERROR );
  }

  @Test
  public void testCreateWebApplicationContext() throws Exception {
    WebApplicationContext webApplicationContext =
      solutionContextListener.createWebApplicationContext( "http://localhost:8080/pentaho", context );
    assertNotNull( webApplicationContext );
  }

  @Test
  public void testShowInitializationMessage() throws Exception {
    LocaleHelper.setThreadLocaleOverride( Locale.ENGLISH );
    try {
      PentahoSystem.registerObjectFactory( objectFactory );
      IVersionHelper versionHelper = mock( IVersionHelper.class );
      PentahoSystem.registerObject( versionHelper );

      when( versionHelper.getVersionInformation( PentahoSystem.class ) ).thenReturn( "version info" );

      when( objectFactory.objectDefined( IVersionHelper.class.getSimpleName() ) ).thenReturn( true );

      solutionContextListener.solutionPath = "solution-path";
      // it just prints out to standard out, nothing to verify

      ByteArrayOutputStream captureStdOut = new ByteArrayOutputStream();
      ByteArrayOutputStream captureStdErr = new ByteArrayOutputStream();

      System.setOut( new PrintStream( captureStdOut ) );
      System.setErr( new PrintStream( captureStdErr ) );

      solutionContextListener.showInitializationMessage( true, "http://localhost:8080/pentaho" );
      assertTrue( captureStdOut.toString()
        .contains( "Helix BI Platform server is ready. (version info) Fully Qualified Server Url = "
          + "http://localhost:8080/pentaho, Solution Path = solution-path" ) );

      solutionContextListener.showInitializationMessage( false, "http://localhost:8080/pentaho" );
      assertTrue( captureStdErr.toString().contains(
        "Helix BI Platform server failed to properly initialize. The system will not be available for requests. "
          + "(version info) Fully Qualified Server Url = http://localhost:8080/pentaho, Solution Path = solution-path" ) );
    } finally {
      LocaleHelper.setThreadLocaleOverride( null );
    }
  }

  @Test
  public void testGetContextPath() throws Exception {
    assertEquals( SolutionContextListener.contextPath, solutionContextListener.getContextPath() );
  }

  @Test
  public void testGetRootPath() throws Exception {
    assertEquals( SolutionContextListener.solutionPath, solutionContextListener.getRootPath() );
  }

  @Test
  public void testContextDestroyed() throws Exception {
    solutionContextListener.contextDestroyed( contextEvent );
    assertEquals( PentahoSystem.SYSTEM_NOT_INITIALIZED, PentahoSystem.getInitializedStatus() );
  }

  @Test
  public void testLogStartupResult_success() {
    TestAppender appender = attachAppender();
    try {
      solutionContextListener.logStartupResult( true, 1234L, null );
      assertTrue( "expected one success end line with the elapsed time, got: " + appender.getLog(),
        appender.getLog().stream().anyMatch( m -> m.equals( "Helix BI Platform started in 1234 ms." ) ) );
    } finally {
      detachAppender( appender );
    }
  }

  @Test
  public void testLogStartupResult_failureWithException() {
    TestAppender appender = attachAppender();
    try {
      solutionContextListener.logStartupResult( false, 5678L, new RuntimeException( "boom" ) );
      assertTrue( "expected one failure end line with the elapsed time, got: " + appender.getLog(),
        appender.getLog().stream().anyMatch( m -> m.equals( "Helix BI Platform failed to start after 5678 ms." ) ) );
    } finally {
      detachAppender( appender );
    }
  }

  private static final String LISTENER_LOGGER = SolutionContextListener.STARTUP_LOGGER_NAME;
  private Level savedLevel;

  private TestAppender attachAppender() {
    TestAppender appender = new TestAppender();
    appender.start();
    LoggerContext ctx = (LoggerContext) LogManager.getContext( false );
    Configuration config = ctx.getConfiguration();
    config.addAppender( appender );
    // attach to the config that actually governs the listener logger (may be an ancestor such as org.pentaho.platform),
    // and lower its level so the INFO success line is generated even when the test log config filters INFO.
    LoggerConfig lc = config.getLoggerConfig( LISTENER_LOGGER );
    savedLevel = lc.getLevel();
    lc.addAppender( appender, Level.DEBUG, null );
    lc.setLevel( Level.DEBUG );
    ctx.updateLoggers();
    return appender;
  }

  private void detachAppender( TestAppender appender ) {
    LoggerContext ctx = (LoggerContext) LogManager.getContext( false );
    Configuration config = ctx.getConfiguration();
    LoggerConfig lc = config.getLoggerConfig( LISTENER_LOGGER );
    lc.removeAppender( appender.getName() );
    lc.setLevel( savedLevel );
    ctx.updateLoggers();
    appender.stop();
  }

  static class TestAppender extends AbstractAppender {
    private final List<String> log = Collections.synchronizedList( new ArrayList<>() );

    TestAppender() {
      super( "CwbA447TestAppender", null, PatternLayout.createDefaultLayout(), true, Property.EMPTY_ARRAY );
    }

    @Override
    public void append( LogEvent event ) {
      log.add( event.getMessage().getFormattedMessage() );
    }

    List<String> getLog() {
      return log;
    }
  }
}
