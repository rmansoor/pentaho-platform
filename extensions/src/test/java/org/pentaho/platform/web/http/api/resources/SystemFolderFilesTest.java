/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.api.resources;

import jakarta.ws.rs.core.Response;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.repository2.unified.ExceptionLoggingDecorator;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/** The file API, as a user who may read and create content: copying, moving, renaming or removing doesn't reach SSO's files. */
public class SystemFolderFilesTest {
  private static final String TOKENS = "/etc/helix-sso/tokens";
  private static final String TOKEN = TOKENS + "/token-a";

  private final IUnifiedRepository stored = mock( IUnifiedRepository.class );

  private interface Call {
    Response call() throws Exception;
  }

  @Before
  public void setUp() throws Exception {
    PentahoSystem.clearObjectFactory();
    PentahoSessionHolder.setSession( new StandaloneSession( "pub" ) );
    ISecurityHelper security = mock( ISecurityHelper.class );
    when( security.runAsSystem( any() ) ).thenAnswer( call -> ( (Callable<?>) call.getArgument( 0 ) ).call() );
    SecurityHelper.setMockInstance( security );
    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( anyString() ) ).thenAnswer( call -> call.getArgument( 0, String.class ).startsWith( "org.pentaho.repository" )
      || "org.pentaho.security.publish".equals( call.getArgument( 0 ) ) );
    PentahoSystem.registerObject( policy );
    PentahoSystem.registerObject( new ExceptionLoggingDecorator( stored, Map.of() ), IUnifiedRepository.class );
    when( stored.getReservedChars() ).thenReturn( List.of( '/', '\\' ) );
    // /etc holds SSO's folder and another one
    when( stored.getChildren( org.mockito.ArgumentMatchers.any( org.pentaho.platform.api.repository2.unified.RepositoryRequest.class ) ) )
      .thenAnswer( call -> "/etc".equals( call.getArgument( 0, org.pentaho.platform.api.repository2.unified.RepositoryRequest.class ).getPath() )
        ? List.of( stored.getFile( "/etc/helix-sso" ), stored.getFile( "/etc/other" ) ) : List.of() );
    for ( String path : List.of( "/", "/etc", "/etc/helix-sso", TOKENS, "/etc/other", "/home", "/home/pub" ) ) {
      file( path, true );
    }
    file( TOKEN, false );
    file( "/home/pub/token-b", false );
  }

  @After
  public void tearDown() {
    SecurityHelper.setMockInstance( null );
    PentahoSessionHolder.removeSession();
    PentahoSystem.clearObjectFactory();
  }

  /** The id of a file is its path. */
  private void file( String path, boolean folder ) {
    RepositoryFile file = new RepositoryFile.Builder( path, path.substring( path.lastIndexOf( '/' ) + 1 ) )
      .path( path ).folder( folder ).build();
    when( stored.getFile( path ) ).thenReturn( file );
    when( stored.getFileById( path ) ).thenReturn( file );
  }

  private static FileResource files() {
    FileResource files = new FileResource();
    files.httpServletRequest = mock( jakarta.servlet.http.HttpServletRequest.class );
    return files;
  }

  @Test
  public void nothingGetsThrough() throws Exception {
    Map<String, Call> calls = new LinkedHashMap<>();
    for ( int mode : new int[] { 1, 2, 3 } ) {
      calls.put( "copy out, mode " + mode, () -> files().doCopyFiles( ":home:pub", mode, TOKEN ) );
      calls.put( "copy in, mode " + mode, () -> files().doCopyFiles( ":etc:helix-sso:tokens", mode, "/home/pub/token-b" ) );
    }
    calls.put( "copy /etc", () -> files().doCopyFiles( ":home:pub", 2, "/etc" ) );
    calls.put( "move in", () -> files().doMove( ":etc:helix-sso:tokens", "/home/pub/token-b" ) );
    calls.put( "move out", () -> files().doMove( ":home:pub", TOKEN ) );
    calls.put( "rename", () -> files().doRename( ":etc:helix-sso:tokens:token-a", "token-z" ) );
    calls.put( "trash", () -> files().doDeleteFiles( TOKEN ) );
    calls.put( "delete", () -> files().doDeleteFilesPermanent( TOKEN ) );
    calls.put( "trash /etc", () -> files().doDeleteFiles( "/etc" ) );
    calls.put( "content", () -> files().doGetFileOrDir( ":etc:helix-sso:tokens:token-a" ) );
    for ( Map.Entry<String, Call> call : calls.entrySet() ) {
      clearInvocations( stored );
      Response answer = call.getValue().call();
      if ( call.getKey().equals( "copy /etc" ) ) {
        // copies what the user may see of /etc into a new folder: nothing of SSO's goes along
        mockingDetails( stored ).getInvocations().forEach( done -> assertTrue( call.getKey() + " called " + done,
          done.getMethod().getName().matches( "getFile(ById)?" ) || !done.toString().contains( "helix-sso" ) ) );
        continue;
      }
      assertNotEquals( call.getKey(), 200, answer.getStatus() );
      mockingDetails( stored ).getInvocations().forEach( done -> assertTrue( call.getKey() + " called " + done,
        done.getMethod().getName().matches( "(get(?!Data)|has|canUnlock).*" ) ) );
    }
  }
}
