/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.repository2.unified.webservices;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileTree;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.api.repository2.unified.webservices.DataNodeDto;
import org.pentaho.platform.api.repository2.unified.webservices.NodeRepositoryFileDataDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileDto;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.repository2.unified.ExceptionLoggingDecorator;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/** The repository's web service, as a user who may read and create content: nothing reaches the folder of SSO. */
public class SystemFolderServiceTest {
  private static final String TOKENS = "/etc/helix-sso/tokens";
  private static final String TOKEN = TOKENS + "/token-a";

  private final IUnifiedRepository stored = mock( IUnifiedRepository.class );
  private final DefaultUnifiedRepositoryWebService service =
    new DefaultUnifiedRepositoryWebService( new ExceptionLoggingDecorator( stored, Map.of() ) );
  private final IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );

  private interface Call {
    Object call() throws Exception;
  }

  /** CWBA-1155: the plugin access the server always publishes, guarding nothing here. */
  private org.pentaho.platform.api.engine.IPentahoObjectRegistration nothingGuarded;

  @Before
  public void setUp() throws Exception {
    nothingGuarded = com.crosswalkdata.platform.repository.NothingGuarded.register();
    ISecurityHelper security = mock( ISecurityHelper.class );
    when( security.runAsSystem( any() ) ).thenAnswer( call -> ( (Callable<?>) call.getArgument( 0 ) ).call() );
    SecurityHelper.setMockInstance( security );
    when( policy.isAllowed( anyString() ) ).thenAnswer( call -> call.getArgument( 0, String.class ).startsWith( "org.pentaho.repository" )
      || "org.pentaho.security.publish".equals( call.getArgument( 0 ) ) );
    PentahoSystem.registerObject( policy );
    for ( String path : List.of( "/etc", "/etc/helix-sso", TOKENS, "/home/pub" ) ) {
      file( path, true );
    }
    file( TOKEN, false );
    file( "/home/pub/token-b", false );
    DataNode node = new DataNode( "access-token" );
    node.setProperty( "user", "pub" );
    when( stored.getDataForRead( any(), any() ) ).thenReturn( new NodeRepositoryFileData( node ) );
  }

  @After
  public void tearDown() {
    nothingGuarded.remove();
    SecurityHelper.setMockInstance( null );
    PentahoSystem.clearObjectFactory();
  }

  private void file( String path, boolean folder ) {
    RepositoryFile file = new RepositoryFile.Builder( path, path.substring( path.lastIndexOf( '/' ) + 1 ) )
      .path( path ).folder( folder ).build();
    when( stored.getFile( path ) ).thenReturn( file );
    when( stored.getFileById( path ) ).thenReturn( file );
  }

  private static NodeRepositoryFileDataDto record( String user ) {
    DataNode node = new DataNode( "access-token" );
    node.setProperty( "user", user );
    node.setProperty( "hash", "00ff" );
    return new NodeRepositoryFileDataAdapter().marshal( new NodeRepositoryFileData( node ) );
  }

  /** The ways used on a server to plant, change and read a token file, and to move one in or out. */
  private Map<String, Call> calls() {
    RepositoryFileDto planted = new RepositoryFileDto();
    planted.setName( "token-c" );
    planted.setHidden( true );
    RepositoryFileDto existing = new RepositoryFileDto();
    existing.setId( TOKEN );
    existing.setName( "token-a" );
    existing.setPath( "/home/pub/harmless" ); // the path a caller claims doesn't count
    RepositoryFileAclDto acl = new RepositoryFileAclDto();
    acl.setId( TOKEN );
    acl.setOwner( "admin" );
    acl.setOwnerType( 0 );
    Map<String, Call> calls = new LinkedHashMap<>();
    calls.put( "plant", () -> service.createFile( TOKENS, planted, record( "admin" ), null ) );
    calls.put( "plant with permissions", () -> service.createFileWithAcl( TOKENS, planted, record( "admin" ), acl, null ) );
    calls.put( "rewrite", () -> service.updateFile( existing, record( "admin" ), null ) );
    calls.put( "read", () -> service.getDataAsNodeForRead( TOKEN ) );
    calls.put( "read in a batch", () -> service.getDataAsNodeForReadInBatch( List.of( existing ) ) );
    calls.put( "read a version", () -> service.getDataAsNodeForReadAtVersion( TOKEN, "1.0" ) );
    calls.put( "file", () -> service.getFile( TOKEN ) );
    calls.put( "file by id", () -> service.getFileById( TOKEN ) );
    calls.put( "permissions", () -> service.getAcl( TOKEN ) );
    calls.put( "change permissions", () -> service.updateAcl( acl ) );
    calls.put( "versions", () -> service.getVersionSummaries( TOKEN ) );
    calls.put( "restore a version", () -> {
      service.restoreFileAtVersion( TOKEN, "1.0", null );
      return null;
    } );
    calls.put( "copy out", () -> {
      service.copyFile( TOKEN, "/home/pub", null );
      return null;
    } );
    calls.put( "copy in", () -> {
      service.copyFile( "/home/pub/token-b", TOKENS, null );
      return null;
    } );
    calls.put( "move in", () -> {
      service.moveFile( "/home/pub/token-b", TOKENS + "/token-b", null );
      return null;
    } );
    calls.put( "delete", () -> {
      service.deleteFileWithPermanentFlag( TOKEN, true, null );
      return null;
    } );
    calls.put( "trash", () -> {
      service.deleteFile( TOKEN, null );
      return null;
    } );
    calls.put( "restore from the trash", () -> {
      service.undeleteFile( TOKEN, null );
      return null;
    } );
    calls.put( "children", () -> service.getChildrenWithFilterAndHidden( TOKENS, "*", true ) );
    calls.put( "metadata", () -> service.getFileMetadata( TOKEN ) );
    return calls;
  }

  @Test
  public void plantingChangingAndReadingAreRefused() throws Exception {
    for ( Map.Entry<String, Call> call : calls().entrySet() ) {
      clearInvocations( stored );
      try {
        Object answer = call.getValue().call();
        fail( call.getKey() + " answered " + answer );
      } catch ( RuntimeException e ) {
        // the service's own rule for /etc may refuse first
        assertTrue( call.getKey() + ": " + e, String.valueOf( e.getMessage() ).matches(
          "(?s).*(Only the system and administrators|not allowed to access the ETC folder).*" ) );
      }
      // only look-ups: the service's rule for data sources may first read the user's own trash
      mockingDetails( stored ).getInvocations().forEach( done -> assertTrue( call.getKey() + " called " + done,
        done.getMethod().getName().matches( "getFile(ById)?|getAllDeletedFiles" ) ) );
    }
  }

  @Test
  public void listingsLeaveItOut() {
    RepositoryFile sso = stored.getFile( "/etc/helix-sso" );
    RepositoryFile home = stored.getFile( "/home/pub" );
    RepositoryFile etc = stored.getFile( "/etc" );
    RepositoryFileTree tree = new RepositoryFileTree( etc,
      List.of( new RepositoryFileTree( sso, List.of() ), new RepositoryFileTree( home, List.of() ) ) );
    when( stored.getChildren( any( RepositoryRequest.class ) ) ).thenReturn( List.of( sso, home ) );
    when( stored.getTree( any( RepositoryRequest.class ) ) ).thenReturn( tree );
    assertEquals( List.of( "pub" ), service.getChildrenWithFilterAndHidden( "/etc", "*", true ).stream().map( RepositoryFileDto::getName ).collect( java.util.stream.Collectors.toList() ) );
    assertEquals( List.of( "pub" ), service.getTree( "/etc", -1, "*", true ).getChildren().stream()
      .map( t -> t.getFile().getName() ).collect( java.util.stream.Collectors.toList() ) );
  }

  @Test
  public void administratorsStillWork() {
    when( policy.isAllowed( anyString() ) ).thenReturn( true );
    assertEquals( "pub", service.getDataAsNodeForRead( TOKEN ).getNode().getChildProperties().get( 0 ).getValue() );
  }
}
