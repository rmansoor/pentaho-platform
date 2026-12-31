/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.action.ActionInvokeStatus;
import org.pentaho.platform.api.action.IAction;
import org.pentaho.platform.api.action.IActionInvokeStatus;
import org.pentaho.platform.api.action.IActionInvoker;
import org.pentaho.platform.api.action.IStreamingAction;
import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.scheduler2.ICloudOutputTarget;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-541: a report's HTML saved to a cloud connection as one page with its pictures in it. */
public class CloudHtmlPageTest {
  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private final IActionInvoker delegate = mock( IActionInvoker.class );
  private final IAction action = mock( IAction.class );
  private final ICloudOutputTarget target = mock( ICloudOutputTarget.class );
  private final IStreamingAction html = mock( IStreamingAction.class );
  private File pictures;
  private IApplicationContext before;

  @Before
  public void setUp() throws Exception {
    IPentahoSession session = mock( IPentahoSession.class );
    when( session.getName() ).thenReturn( "suzy" );
    PentahoSessionHolder.setSession( session );
    PentahoSystem.registerObject( target );
    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( anyString() ) ).thenReturn( true );
    PentahoSystem.registerObject( policy );
    when( target.check( anyString(), anyString(), anyString() ) ).thenReturn( ICloudOutputTarget.Check.OK );
    when( target.describe( "c1" ) ).thenReturn( "Reports bucket" );
    org.pentaho.platform.api.engine.ISecurityHelper passThrough = mock( org.pentaho.platform.api.engine.ISecurityHelper.class );
    when( passThrough.runAsUser( anyString(), org.mockito.ArgumentMatchers.<Callable<Object>>any() ) )
      .thenAnswer( i -> ( (Callable<?>) i.getArgument( 1 ) ).call() );
    org.pentaho.platform.engine.security.SecurityHelper.setMockInstance( passThrough );
    pictures = tmp.newFolder( "system", "tmp" );
    before = PentahoSystem.getApplicationContext();
    IApplicationContext ctx = mock( IApplicationContext.class );
    when( ctx.getFileOutputPath( "system/tmp/" ) ).thenReturn( pictures.getPath() );
    PentahoSystem.setApplicationContext( ctx );
    when( html.getMimeType( any() ) ).thenReturn( "text/html" );
  }

  @After
  public void tearDown() {
    PentahoSystem.setApplicationContext( before );
    org.pentaho.platform.engine.security.SecurityHelper.setMockInstance( null );
    PentahoSystem.clearObjectFactory();
    PentahoSessionHolder.removeSession();
  }

  private CloudOutputStreamProvider provider( String input ) {
    CloudOutputStreamProvider p = new CloudOutputStreamProvider( input, "/home/suzy/Sales.*", false, null, "c1", "reports", "Sales" );
    p.setStreamingAction( html );
    return p;
  }

  private static Map<String, Object> params( CloudOutputStreamProvider provider, String outputTarget ) {
    Map<String, Object> params = new HashMap<>();
    params.put( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER, provider );
    params.put( "output-target", outputTarget );
    return params;
  }

  /** As the report engine does: a picture in the temporary folder, linked through the run's pattern. */
  private void runsLikeTheEngine( Map<String, Object> params, CloudOutputStreamProvider provider, boolean succeeds ) throws Exception {
    when( delegate.invokeAction( action, "suzy", params ) ).thenAnswer( i -> {
      String pattern = String.valueOf( params.get( "content-handler-pattern" ) );
      Files.write( new File( pictures, "logo42.png" ).toPath(), HtmlPagePicturesTest.PNG );
      String src = "/pentaho/" + pattern.replace( "{0}", "logo42.png" );
      try ( OutputStream out = provider.getOutputStream() ) {
        out.write( ( "<html><img src=\"" + src + "\"> Umsatz €</html>" ).getBytes( StandardCharsets.UTF_8 ) );
      }
      ActionInvokeStatus status = new ActionInvokeStatus();
      status.setStreamProvider( provider );
      status.setExecutionStatus( succeeds );
      return status;
    } );
  }

  @Test
  public void aReportsHtmlIsOnePageWithItsPicturesUploadedOnceAsTheOwner() throws Exception {
    ByteArrayOutputStream uploaded = new ByteArrayOutputStream();
    when( target.open( eq( "c1" ), anyString(), eq( "suzy" ), eq( "Sales" ), anyBoolean() ) ).thenReturn( uploaded );
    CloudOutputStreamProvider provider = provider( "/public/Sales.prpt" );
    Map<String, Object> params = params( provider, "table/html;page-mode=page" );
    runsLikeTheEngine( params, provider, true );

    IActionInvokeStatus status = new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params );

    assertTrue( String.valueOf( status.getThrowable() ), status.isExecutionSuccessful() );
    assertEquals( Boolean.FALSE, params.get( "useJcr" ) );
    assertEquals( "table/html;page-mode=stream", params.get( "output-target" ) );
    assertTrue( String.valueOf( params.get( "content-handler-pattern" ) ).matches( "helix-embed/[0-9a-f]{32}/\\{0\\}" ) );
    assertEquals( "<html><img src=\"data:image/png;base64," + Base64.getEncoder().encodeToString( HtmlPagePicturesTest.PNG )
      + "\"> Umsatz €</html>", uploaded.toString( StandardCharsets.UTF_8 ) );
    // the owner's access was checked for the upload
    verify( target, org.mockito.Mockito.atLeast( 2 ) ).check( "c1", "reports", "suzy" );
    assertFalse( "the picture is gone", new File( pictures, "logo42.png" ).exists() );
  }

  @Test
  public void aScheduleKeptAtTheDefaultTypeSavesTheReportsHtml() throws Exception {
    // CWBA-1428: the schedule dialog's default type sends no output-target; the engine then writes HTML on its own
    ByteArrayOutputStream uploaded = new ByteArrayOutputStream();
    when( target.open( eq( "c1" ), anyString(), eq( "suzy" ), eq( "Sales" ), anyBoolean() ) ).thenReturn( uploaded );
    CloudOutputStreamProvider provider = provider( "/public/Sales.prpt" );
    Map<String, Object> params = params( provider, null );
    params.remove( "output-target" );
    runsLikeTheEngine( params, provider, true );

    IActionInvokeStatus status = new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params );

    assertTrue( String.valueOf( status.getThrowable() ), status.isExecutionSuccessful() );
    assertFalse( "the engine still chooses the type", params.containsKey( "output-target" ) );
    assertEquals( Boolean.FALSE, params.get( "useJcr" ) );
    assertTrue( String.valueOf( params.get( "content-handler-pattern" ) ).matches( "helix-embed/[0-9a-f]{32}/\\{0\\}" ) );
    assertEquals( "<html><img src=\"data:image/png;base64," + Base64.getEncoder().encodeToString( HtmlPagePicturesTest.PNG )
      + "\"> Umsatz €</html>", uploaded.toString( StandardCharsets.UTF_8 ) );
    assertFalse( "the picture is gone", new File( pictures, "logo42.png" ).exists() );
  }

  @Test
  public void aReportThatLocksItsHtmlTypeIsSavedEvenWhenPdfWasAsked() throws Exception {
    // CWBA-1428: a report can lock its own output type, so HTML may come out of a run that asked for PDF
    ByteArrayOutputStream uploaded = new ByteArrayOutputStream();
    when( target.open( eq( "c1" ), anyString(), eq( "suzy" ), eq( "Sales" ), anyBoolean() ) ).thenReturn( uploaded );
    CloudOutputStreamProvider provider = provider( "/public/Sales.prpt" );
    Map<String, Object> params = params( provider, "pageable/pdf" );
    runsLikeTheEngine( params, provider, true );

    IActionInvokeStatus status = new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params );

    assertTrue( String.valueOf( status.getThrowable() ), status.isExecutionSuccessful() );
    assertEquals( "a requested PDF is left as it is", "pageable/pdf", params.get( "output-target" ) );
    assertTrue( uploaded.toString( StandardCharsets.UTF_8 ).startsWith( "<html><img src=\"data:image/png;base64," ) );
  }

  @Test
  public void aRequestedPdfIsLeftAsItIs() {
    CloudOutputStreamProvider provider = provider( "/public/Sales.prpt" );
    Map<String, Object> params = params( provider, "pageable/pdf" );
    provider.beginRun();
    provider.prepareHtmlPage( params );
    assertEquals( "pageable/pdf", params.get( "output-target" ) );
  }

  @Test
  public void anythingButAReportIsLeftAsItIs() {
    CloudOutputStreamProvider provider = provider( "/public/Sales.ktr" );
    Map<String, Object> params = params( provider, null );
    params.remove( "output-target" );
    provider.beginRun();
    provider.prepareHtmlPage( params );
    assertFalse( params.containsKey( "content-handler-pattern" ) );
    assertFalse( params.containsKey( "useJcr" ) );
  }

  @Test
  public void aFailedRunSavesNothingAndLeavesNoPictures() throws Exception {
    CloudOutputStreamProvider provider = provider( "/public/Sales.prpt" );
    Map<String, Object> params = params( provider, "table/html;page-mode=page" );
    runsLikeTheEngine( params, provider, false );

    IActionInvokeStatus status = new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params );

    assertFalse( status.isExecutionSuccessful() );
    verify( target, never() ).open( anyString(), anyString(), anyString(), anyString(), anyBoolean() );
    assertFalse( new File( pictures, "logo42.png" ).exists() );
  }

  @Test
  public void aPageOverTheLimitFailsTheRunWithItsReason() throws Exception {
    org.pentaho.platform.api.engine.ISystemSettings settings = mock( org.pentaho.platform.api.engine.ISystemSettings.class );
    when( settings.getSystemSetting( eq( CloudOutputStreamProvider.MAX_HTML_MB ), any() ) ).thenReturn( "1" );
    PentahoSystem.setSystemSettingsService( settings );
    try {
      CloudOutputStreamProvider provider = provider( "/public/Sales.prpt" );
      Map<String, Object> params = params( provider, "table/html;page-mode=page" );
      when( delegate.invokeAction( action, "suzy", params ) ).thenAnswer( i -> {
        try ( OutputStream out = provider.getOutputStream() ) {
          out.write( new byte[ 2 * 1024 * 1024 ] );
        }
        ActionInvokeStatus status = new ActionInvokeStatus();
        status.setStreamProvider( provider );
        status.setExecutionStatus( true );
        return status;
      } );

      IActionInvokeStatus status = new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params );

      assertFalse( status.isExecutionSuccessful() );
      assertNotNull( status.getThrowable() );
      assertTrue( status.getThrowable().getMessage(), status.getThrowable().getMessage().contains( "larger than the limit of 1 MB" ) );
      verify( target, never() ).open( anyString(), anyString(), anyString(), anyString(), anyBoolean() );
    } finally {
      PentahoSystem.setSystemSettingsService( null );
    }
  }

  @Test
  public void htmlFromAnythingButAReportIsStillRefusedAtTheRun() throws Exception {
    CloudOutputStreamProvider provider = provider( "/public/Sales.xanalyzer" );
    Map<String, Object> params = params( provider, "table/html;page-mode=page" );
    when( delegate.invokeAction( action, "suzy", params ) ).thenAnswer( i -> {
      provider.getOutputStream();
      return null;
    } );
    try {
      new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params );
    } catch ( java.io.IOException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "only for a report (.prpt)" ) );
    }
    assertFalse( params.containsKey( "useJcr" ) );
    verify( target, never() ).open( anyString(), anyString(), anyString(), anyString(), anyBoolean() );
  }
}
