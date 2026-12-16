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

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.action.ActionInvokeStatus;
import org.pentaho.platform.api.action.IAction;
import org.pentaho.platform.api.action.IActionInvokeStatus;
import org.pentaho.platform.api.action.IActionInvoker;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.scheduler2.ICloudOutputTarget;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** CWBA-377: a cloud run whose output wasn't saved fails; every other run passes through untouched. */
public class CloudRunActionInvokerTest {
  private final IActionInvoker delegate = mock( IActionInvoker.class );
  private final IAction action = mock( IAction.class );
  private final ICloudOutputTarget target = mock( ICloudOutputTarget.class );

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
    // the output is finished as the run's user: here, as it is
    org.pentaho.platform.api.engine.ISecurityHelper passThrough = mock( org.pentaho.platform.api.engine.ISecurityHelper.class );
    when( passThrough.runAsUser( anyString(), org.mockito.ArgumentMatchers.<java.util.concurrent.Callable<Object>>any() ) )
      .thenAnswer( i -> ( (java.util.concurrent.Callable<?>) i.getArgument( 1 ) ).call() );
    when( passThrough.runAsAnonymous( org.mockito.ArgumentMatchers.<java.util.concurrent.Callable<Object>>any() ) )
      .thenAnswer( i -> ( (java.util.concurrent.Callable<?>) i.getArgument( 0 ) ).call() );
    org.pentaho.platform.engine.security.SecurityHelper.setMockInstance( passThrough );
  }

  @After
  public void tearDown() {
    org.pentaho.platform.engine.security.SecurityHelper.setMockInstance( null );
    PentahoSystem.clearObjectFactory();
    PentahoSessionHolder.removeSession();
  }

  private static Map<String, Object> run( Object provider ) {
    Map<String, Object> params = new HashMap<>();
    if ( provider != null ) {
      params.put( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER, provider );
    }
    params.put( "TopCount", "3" );
    return params;
  }

  private static CloudOutputStreamProvider cloud() {
    return new CloudOutputStreamProvider( "/public/Sales.prpt", "/home/suzy/Sales.*", false, null, "c1", "reports", "Sales" );
  }

  @Test
  public void otherRunsPassThroughWithTheSameStatusAndException() throws Exception {
    CloudRunActionInvoker invoker = new CloudRunActionInvoker( delegate );
    // a repository report, Run in background (also a repository provider), a PDI job (no provider)
    for ( Object provider : new Object[] { new RepositoryFileStreamProvider( "/public/a.prpt", "/home/suzy/a.*", true ),
      new RepositoryFileStreamProvider( "/public/b.prpt", "/home/suzy/b.*", false, "yyyy" ), null } ) {
      Map<String, Object> params = run( provider );
      IActionInvokeStatus status = new ActionInvokeStatus();
      status.setExecutionStatus( true );
      when( delegate.invokeAction( action, "suzy", params ) ).thenReturn( status );
      assertSame( status, invoker.invokeAction( action, "suzy", params ) );
      assertTrue( status.isExecutionSuccessful() );

      IllegalStateException boom = new IllegalStateException( "boom" );
      when( delegate.invokeAction( action, "suzy", params ) ).thenThrow( boom );
      try {
        invoker.invokeAction( action, "suzy", params );
        fail();
      } catch ( IllegalStateException e ) {
        assertSame( boom, e );
      }
    }
    when( delegate.isSupportedAction( action ) ).thenReturn( true );
    assertTrue( invoker.isSupportedAction( action ) );
  }

  /** The plugin's invoker, as it treats the stream: opened, written, closed quietly after the action. */
  private void runsLikeThePlugin( Map<String, Object> params, CloudOutputStreamProvider provider, boolean open ) throws Exception {
    when( delegate.invokeAction( action, "suzy", params ) ).thenAnswer( i -> {
      ActionInvokeStatus status = new ActionInvokeStatus();
      status.setStreamProvider( provider );
      if ( open ) {
        OutputStream out = provider.getOutputStream();
        out.write( "report".getBytes() );
        try {
          out.close();
        } catch ( IOException ignored ) {
          // IOUtils.closeQuietly
        }
      }
      status.setExecutionStatus( true );
      return status;
    } );
  }

  @Test
  public void aSavedOutputIsASuccessfulRun() throws Exception {
    ByteArrayOutputStream uploaded = new ByteArrayOutputStream();
    when( target.open( anyString(), anyString(), anyString(), anyString(), anyBoolean() ) ).thenReturn( uploaded );
    CloudOutputStreamProvider provider = cloud();
    Map<String, Object> params = run( provider );
    runsLikeThePlugin( params, provider, true );

    IActionInvokeStatus status = new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params );

    assertTrue( status.isExecutionSuccessful() );
    assertEquals( "report", uploaded.toString() );
  }

  @Test
  public void aFailedUploadFailsTheRunThoughThePluginClosesQuietly() throws Exception {
    when( target.open( anyString(), anyString(), anyString(), anyString(), anyBoolean() ) ).thenReturn( new ByteArrayOutputStream() {
      @Override
      public void close() throws IOException {
        throw new IOException( "upload refused by the bucket" );
      }
    } );
    CloudOutputStreamProvider provider = cloud();
    Map<String, Object> params = run( provider );
    runsLikeThePlugin( params, provider, true );

    IActionInvokeStatus status = new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params );

    assertFalse( status.isExecutionSuccessful() );
    assertTrue( status.getThrowable().getMessage(), status.getThrowable().getMessage().contains( "upload refused by the bucket" ) );
  }

  @Test
  public void anOutputThatAlreadyExistsWithoutOverwriteFailsTheRun() throws Exception {
    when( target.open( anyString(), anyString(), anyString(), anyString(), anyBoolean() ) )
      .thenThrow( new FileAlreadyExistsException( "reports/Sales.pdf" ) );
    CloudOutputStreamProvider provider = cloud();
    Map<String, Object> params = run( provider );
    when( delegate.invokeAction( action, "suzy", params ) ).thenAnswer( i -> {
      ActionInvokeStatus status = new ActionInvokeStatus();
      status.setStreamProvider( provider );
      try {
        provider.getOutputStream();
      } catch ( IOException e ) {
        status.setThrowable( e ); // as the plugin records a failed stream
      }
      return status;
    } );

    IActionInvokeStatus status = new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params );

    assertFalse( status.isExecutionSuccessful() );
  }

  @Test
  public void aRunThatNeverOpenedOrNeverClosedItsOutputFails() throws Exception {
    CloudOutputStreamProvider provider = cloud();
    Map<String, Object> params = run( provider );
    runsLikeThePlugin( params, provider, false );
    IActionInvokeStatus status = new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params );
    assertFalse( status.isExecutionSuccessful() );
    assertTrue( status.getThrowable().getMessage().contains( "produced no output" ) );

    when( target.open( anyString(), anyString(), anyString(), anyString(), anyBoolean() ) ).thenReturn( new ByteArrayOutputStream() );
    CloudOutputStreamProvider left = cloud();
    Map<String, Object> leftParams = run( left );
    when( delegate.invokeAction( action, "suzy", leftParams ) ).thenAnswer( i -> {
      left.getOutputStream().write( 1 ); // never closed
      ActionInvokeStatus s = new ActionInvokeStatus();
      s.setStreamProvider( left );
      s.setExecutionStatus( true );
      return s;
    } );
    status = new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", leftParams );
    assertFalse( status.isExecutionSuccessful() );
    assertTrue( status.getThrowable().getMessage().contains( "didn't finish" ) );
  }

  /** A target stream that records whether it was uploaded (closed) or aborted. */
  public static class Spool extends ByteArrayOutputStream {
    public boolean uploaded;
    public boolean aborted;

    @Override
    public void close() {
      uploaded = true;
    }

    public void abort() {
      aborted = true;
    }
  }

  @Test
  public void aReportThatFailsHalfwayIsntUploadedEvenIfItsStreamWasClosed() throws Exception {
    Spool spool = new Spool();
    when( target.open( anyString(), anyString(), anyString(), anyString(), anyBoolean() ) ).thenReturn( spool );
    CloudOutputStreamProvider provider = cloud();
    Map<String, Object> params = run( provider );
    when( delegate.invokeAction( action, "suzy", params ) ).thenAnswer( i -> {
      OutputStream out = provider.getOutputStream();
      out.write( "half a rep".getBytes() );
      out.close(); // the engine closes it, then the report fails
      ActionInvokeStatus status = new ActionInvokeStatus();
      status.setStreamProvider( provider );
      status.setExecutionStatus( false );
      status.setThrowable( new Exception( "execution failed for an unspecified reason" ) );
      return status;
    } );

    IActionInvokeStatus status = new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params );

    assertFalse( status.isExecutionSuccessful() );
    assertFalse( "a partial output is never uploaded", spool.uploaded );
    assertTrue( spool.aborted );
  }

  @Test
  public void anActionThatThrowsLeavesNothingUploaded() throws Exception {
    Spool spool = new Spool();
    when( target.open( anyString(), anyString(), anyString(), anyString(), anyBoolean() ) ).thenReturn( spool );
    CloudOutputStreamProvider provider = cloud();
    Map<String, Object> params = run( provider );
    IllegalStateException boom = new IllegalStateException( "boom" );
    when( delegate.invokeAction( action, "suzy", params ) ).thenAnswer( i -> {
      provider.getOutputStream().write( 1 );
      throw boom;
    } );
    try {
      new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params );
      fail();
    } catch ( IllegalStateException e ) {
      assertSame( boom, e );
    }
    assertFalse( spool.uploaded );
    assertTrue( spool.aborted );
  }

  @Test
  public void aRunWithNoStatusIsntUploaded() throws Exception {
    Spool spool = new Spool();
    when( target.open( anyString(), anyString(), anyString(), anyString(), anyBoolean() ) ).thenReturn( spool );
    CloudOutputStreamProvider provider = cloud();
    Map<String, Object> params = run( provider );
    when( delegate.invokeAction( action, "suzy", params ) ).thenAnswer( i -> {
      OutputStream out = provider.getOutputStream();
      out.write( 1 );
      out.close();
      return null;
    } );
    assertNull( new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params ) );
    assertFalse( spool.uploaded );
    assertTrue( spool.aborted );
  }

  @Test
  public void aSuccessfulRunIsUploadedOnlyAfterItEnds() throws Exception {
    Spool spool = new Spool();
    when( target.open( anyString(), anyString(), anyString(), anyString(), anyBoolean() ) ).thenReturn( spool );
    CloudOutputStreamProvider provider = cloud();
    Map<String, Object> params = run( provider );
    when( delegate.invokeAction( action, "suzy", params ) ).thenAnswer( i -> {
      OutputStream out = provider.getOutputStream();
      out.write( "report".getBytes() );
      out.close();
      assertFalse( "not during the run", spool.uploaded );
      ActionInvokeStatus status = new ActionInvokeStatus();
      status.setStreamProvider( provider );
      status.setExecutionStatus( true );
      return status;
    } );
    assertTrue( new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params ).isExecutionSuccessful() );
    assertTrue( spool.uploaded );
    assertFalse( spool.aborted );
  }

  @Test
  public void theOutputIsSavedAsTheRunsUserInASessionOfTheirOwn() throws Exception {
    // the run's session is gone when the output is saved; the target checks roles and audits as that user
    org.pentaho.platform.api.engine.ISecurityHelper security = mock( org.pentaho.platform.api.engine.ISecurityHelper.class );
    java.util.List<String> savedAs = new java.util.ArrayList<>();
    when( security.runAsUser( org.mockito.ArgumentMatchers.eq( "suzy" ), org.mockito.ArgumentMatchers.<java.util.concurrent.Callable<Object>>any() ) )
      .thenAnswer( i -> {
        savedAs.add( "suzy" );
        return ( (java.util.concurrent.Callable<?>) i.getArgument( 1 ) ).call();
      } );
    org.pentaho.platform.engine.security.SecurityHelper.setMockInstance( security );
    try {
      Spool spool = new Spool() {
        @Override
        public void close() {
          savedAs.add( "upload" );
          super.close();
        }
      };
      when( target.open( anyString(), anyString(), anyString(), anyString(), anyBoolean() ) ).thenReturn( spool );
      CloudOutputStreamProvider provider = cloud();
      Map<String, Object> params = run( provider );
      runsLikeThePlugin( params, provider, true );
      assertTrue( new CloudRunActionInvoker( delegate ).invokeAction( action, "suzy", params ).isExecutionSuccessful() );
      assertEquals( "uploaded inside suzy's own session", java.util.List.of( "suzy", "upload" ), savedAs );
    } finally {
      org.pentaho.platform.engine.security.SecurityHelper.setMockInstance( null );
    }
  }

  @Test
  public void aRunThatBypassesTheWrapperWritesNothing() throws Exception {
    try {
      cloud().getOutputStream();
      fail();
    } catch ( IOException e ) {
      assertEquals( "This server can't confirm uploads to cloud connections, so nothing was saved.", e.getMessage() );
    }
    verifyNoInteractions( target );
  }

  @Test
  public void onceRegisteredTheSchedulerFindsIt() {
    // as ActionAdapterQuartzJob asks: PentahoSystem.get( IActionInvoker.class )
    CloudRunActionInvoker ours = new CloudRunActionInvoker( delegate );
    CloudRunInvokerRegistrar.register( ours );
    assertSame( ours, PentahoSystem.get( IActionInvoker.class ) );
  }

  @Test
  public void anotherRegisteredInvokerIsntCompetedWith() {
    IActionInvoker other = mock( IActionInvoker.class );
    PentahoSystem.registerObject( other );
    assertFalse( CloudRunInvokerRegistrar.install( mock( IScheduler.class ), target ) );
    assertSame( other, PentahoSystem.get( IActionInvoker.class ) );
    assertEquals( 1, PentahoSystem.getAll( IActionInvoker.class ).size() );
  }

  @Test
  public void itIsOnlyMadeWhenTheSchedulersInvokerAndACloudProviderExist() {
    assertNull( CloudRunInvokerRegistrar.create( mock( IScheduler.class ), null ) );
    assertNull( CloudRunInvokerRegistrar.create( null, target ) );
    // the plugin isn't on this class path: its invoker can't be loaded, so nothing is made (and nothing thrown)
    assertNull( CloudRunInvokerRegistrar.create( mock( IScheduler.class ), target ) );
    assertEquals( 0, CloudRunInvokerRegistrar.PRIORITY );
  }
}
