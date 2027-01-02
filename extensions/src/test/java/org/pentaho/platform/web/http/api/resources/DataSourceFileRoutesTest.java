/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.crosswalkdata.platform.api.permissions.IPluginAccess;
import jakarta.ws.rs.core.Response;
import org.glassfish.jersey.media.multipart.FormDataContentDisposition;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.mimetype.IPlatformMimeResolver;
import org.pentaho.platform.api.repository2.unified.IRepositoryContentConverterHandler;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileTree;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileTreeDto;
import org.pentaho.platform.core.mimetype.MimeType;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.plugin.action.mondrian.catalog.IMondrianCatalogService;
import org.pentaho.platform.plugin.services.importer.IPlatformImporter;
import org.pentaho.platform.plugin.services.importer.NameBaseMimeResolver;
import org.pentaho.platform.plugin.services.importer.PentahoPlatformImporter;
import org.pentaho.platform.plugin.services.importer.PlatformImportException;
import org.pentaho.platform.plugin.services.importer.RepositoryFileImportBundle;
import org.pentaho.platform.plugin.services.importer.RepositoryFileImportFileHandler;
import org.pentaho.platform.plugin.services.importexport.ImportSession;
import org.pentaho.platform.plugin.services.importexport.Log4JRepositoryImportLogger;
import org.pentaho.platform.repository2.unified.DataSourceFileRefusedException;
import org.pentaho.platform.repository2.unified.DataSourceFiles;
import org.pentaho.platform.repository2.unified.webservices.jaxws.DefaultUnifiedRepositoryJaxwsWebService;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/**
 * Every address that takes the path or id of a file, with a file of an analysis model, through the real services and
 * importer. The repository is a mock that lets everybody write everywhere, as its built-in rules for /etc do.
 */
public class DataSourceFileRoutesTest {
  private static final String MODEL = "/etc/mondrian/Ref";
  private static final Set<String> CREATE_AND_PUBLISH = Set.of( "org.pentaho.repository.read",
    "org.pentaho.repository.create", "org.pentaho.security.publish" );

  private final IUnifiedRepository repository = mock( IUnifiedRepository.class );
  private final IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
  /** What the model's own permissions give the user. */
  private Set<RepositoryFilePermission> granted = Set.of();

  private interface Route {
    Object call() throws Exception;
  }

  @Before
  public void setUp() throws Exception {
    PentahoSystem.clearObjectFactory();
    PentahoSessionHolder.setSession( new StandaloneSession( "someone" ) );
    ISecurityHelper security = mock( ISecurityHelper.class );
    when( security.runAsSystem( any() ) ).thenAnswer( call -> ( (Callable<?>) call.getArgument( 0 ) ).call() );
    SecurityHelper.setMockInstance( security );

    for ( String path : List.of( "/", "/etc", "/etc/mondrian", MODEL, "/home/someone" ) ) {
      file( path, true );
    }
    file( MODEL + "/schema.xml", false );
    file( MODEL + "/annotations.xml", false );
    when( repository.getReservedChars() ).thenReturn( List.of( '/', '\\' ) );

    DataNode data = new DataNode( "acl node" );
    data.setProperty( "IS_ACL_NODE", true );
    RepositoryFile node = new RepositoryFile.Builder( "acl", "acl" ).path( "/acl" ).build();
    when( repository.getReferrers( MODEL ) ).thenReturn( List.of( node ) );
    when( repository.getDataForRead( "acl", NodeRepositoryFileData.class ) ).thenReturn( new NodeRepositoryFileData( data ) );
    when( repository.getFileById( "acl" ) ).thenAnswer( call -> granted.isEmpty() ? null : node );
    when( repository.hasAccess( eq( "/acl" ), any() ) ).thenAnswer(
      call -> granted.containsAll( (EnumSet<?>) call.getArgument( 1 ) ) );
    PentahoSystem.registerObject( repository );
    PentahoSystem.registerObject( policy );
    PentahoSystem.registerObject( mock( IMondrianCatalogService.class ) );
    // 10.1 checks plugin file types on every change; none are guarded here
    PentahoSystem.registerObject( mock( IPluginAccess.class ), IPluginAccess.class );

    NameBaseMimeResolver types = new NameBaseMimeResolver();
    MimeType xml = new MimeType( "text/xml", "xml" );
    types.addMimeType( xml );
    PentahoSystem.registerObject( types, IPlatformMimeResolver.class );
    PentahoPlatformImporter importer =
      new PentahoPlatformImporter( List.of(), mock( IRepositoryContentConverterHandler.class ) );
    RepositoryFileImportFileHandler files = new RepositoryFileImportFileHandler( List.of( xml ) );
    files.setRepository( repository );
    importer.setDefaultHandler( files );
    importer.setRepositoryImportLogger( new Log4JRepositoryImportLogger() );
    PentahoSystem.registerObject( importer, IPlatformImporter.class );
    ImportSession.iPlatformImporter = importer;
    ImportSession.clearSession();
  }

  @After
  public void tearDown() {
    ImportSession.iPlatformImporter = null;
    ImportSession.clearSession();
    SecurityHelper.setMockInstance( null );
    PentahoSessionHolder.removeSession();
    PentahoSystem.clearObjectFactory();
  }

  /** The id of a file is its path. */
  private void file( String path, boolean folder ) {
    RepositoryFile file = new RepositoryFile.Builder( path, path.substring( path.lastIndexOf( '/' ) + 1 ) )
      .path( path ).folder( folder ).build();
    when( repository.getFile( path ) ).thenReturn( file );
    when( repository.getFileById( path ) ).thenReturn( file );
    when( repository.getAcl( path ) ).thenReturn(
      new RepositoryFileAcl.Builder( path, "admin", org.pentaho.platform.api.repository2.unified.RepositoryFileSid.Type.USER ).build() );
  }

  private void user( Set<String> more, RepositoryFilePermission... permissions ) {
    when( policy.isAllowed( anyString() ) ).thenAnswer(
      call -> CREATE_AND_PUBLISH.contains( call.getArgument( 0 ) ) || more.contains( call.getArgument( 0 ) ) );
    granted = Set.of( permissions );
  }

  private static InputStream content() {
    return new ByteArrayInputStream( "<Schema name=\"other\"/>".getBytes() );
  }

  private static Response importFile( String folder, String name ) throws Exception {
    return new RepositoryImportResource() {
      @Override
      protected void validateImportAccess( String dir ) {
      }
    }.doPostImport( folder, content(), "true", "false", "false", "true", "UTF-8", "INFO",
      mock( FormDataContentDisposition.class ), name );
  }

  private Map<String, Route> changes() {
    FileResource files = new FileResource();
    files.httpServletRequest = mock( jakarta.servlet.http.HttpServletRequest.class );
    RepositoryPublishResource publish = new RepositoryPublishResource();
    DefaultUnifiedRepositoryJaxwsWebService soap = new DefaultUnifiedRepositoryJaxwsWebService( repository );
    String schema = MODEL + "/schema.xml";
    String id = ":etc:mondrian:Ref";
    RepositoryFileDto dto = new RepositoryFileDto();
    dto.setId( schema );
    dto.setPath( "/public/harmless.xml" ); // the path that a caller claims doesn't count
    dto.setName( "schema.xml" );
    Map<String, Route> routes = new LinkedHashMap<>();
    routes.put( "import", () -> importFile( MODEL, "schema.xml" ) );
    routes.put( "import past a dot", () -> importFile( "/public/../etc//mondrian/./Ref", "schema.xml" ) );
    routes.put( "import annotations", () -> importFile( MODEL, "annotations.xml" ) );
    routes.put( "publishfile", () -> publish.writeFile( schema, content(), true, null ) );
    routes.put( "publish file", () -> publish.writeFileWithEncodedName( schema, content(), true, null ) );
    routes.put( "PUT", () -> files.createFile( id + ":schema.xml", content() ) );
    routes.put( "rename a file", () -> files.doRename( id + ":schema.xml", "old" ) );
    routes.put( "rename the folder", () -> files.doRename( id, "Ref2" ) );
    routes.put( "delete a file", () -> files.doDeleteFiles( schema ) );
    routes.put( "delete the folder", () -> files.doDeleteFiles( MODEL ) );
    routes.put( "delete for good", () -> files.doDeleteFilesPermanent( MODEL ) );
    routes.put( "delete all models", () -> files.doDeleteFiles( "/etc/mondrian" ) );
    routes.put( "delete /etc", () -> files.doDeleteFiles( "/etc" ) );
    routes.put( "move", () -> files.doMove( ":home:someone", schema ) );
    routes.put( "service: update", () -> soap.updateBinaryFile( dto, null, null ) );
    routes.put( "service: create", () -> soap.createFile( MODEL, dto, null, null ) );
    routes.put( "service: delete", () -> {
      soap.deleteFileWithPermanentFlag( MODEL, true, null );
      return null;
    } );
    routes.put( "service: move", () -> {
      soap.moveFile( schema, "/home/someone/x.xml", null );
      return null;
    } );
    RepositoryFileAclDto acl = new RepositoryFileAclDto();
    acl.setId( MODEL );
    routes.put( "service: permissions", () -> soap.updateAcl( acl ) );
    routes.put( "service: move in", () -> {
      soap.moveFile( "/home/someone", MODEL, null );
      return null;
    } );
    return routes;
  }

  private Map<String, Route> reads() {
    FileResource files = new FileResource();
    DefaultUnifiedRepositoryJaxwsWebService soap = new DefaultUnifiedRepositoryJaxwsWebService( repository );
    String schema = MODEL + "/schema.xml";
    Map<String, Route> routes = new LinkedHashMap<>();
    for ( int mode : new int[] { 1, 2, 3 } ) {
      routes.put( "copy, mode " + mode, () -> files.doCopyFiles( ":home:someone", mode, schema ) );
    }
    routes.put( "copy the folder", () -> files.doCopyFiles( ":home:someone", 2, MODEL ) );
    routes.put( "copy /etc", () -> files.doCopyFiles( ":home:someone", 2, "/etc" ) );
    // refused for every path under /etc before any permission is asked: answers 403 without a message
    routes.put( "inline (any /etc path)", () -> files.doGetFileAsInline( ":etc:mondrian:Ref:schema.xml" ) );
    routes.put( "content (any /etc path)", () -> files.doGetFileOrDir( ":etc:mondrian:Ref:schema.xml" ) );
    routes.put( "service: content", () -> soap.getDataAsBinaryForRead( schema ) );
    routes.put( "service: node", () -> soap.getDataAsNodeForRead( schema ) );
    routes.put( "service: older content", () -> soap.getDataAsBinaryForReadAtVersion( schema, "1" ) );
    routes.put( "service: copy", () -> {
      soap.copyFile( schema, "/home/someone", null );
      return null;
    } );
    return routes;
  }

  private void assertRefused( Map<String, Route> routes ) throws Exception {
    for ( Map.Entry<String, Route> route : routes.entrySet() ) {
      clearInvocations( repository );
      try {
        Response answer = (Response) route.getValue().call();
        // 10.1 answers a refused import with 500 and the refusal; its 403 comes with the import changes (CWBA-1551)
        final boolean imported = route.getKey().startsWith( "import" );
        assertEquals( route.getKey(), imported ? 500 : 403, answer.getStatus() );
        if ( route.getKey().endsWith( "(any /etc path)" ) ) {
          continue;
        }
        assertTrue( route.getKey() + ": " + answer.getEntity(), String.valueOf( answer.getEntity() ).matches(
          ( imported ? ".*: " : "" ) + "(Files of data sources|You may (change|read)|Only an administrator) .*" ) );
      } catch ( DataSourceFileRefusedException e ) {
        assertTrue( route.getKey(), route.getKey().startsWith( "service" ) );
      }
      mockingDetails( repository ).getInvocations().forEach( call -> assertTrue( route.getKey() + " called " + call,
        call.getMethod().getName().matches( "(get(?!Data)|has).*" )
          || call.toString().contains( "\"acl\"" ) ) );
    }
  }

  @Test
  public void withoutTheRightToManageDataSourcesNothingIsAllowed() throws Exception {
    for ( RepositoryFilePermission[] permissions : new RepositoryFilePermission[][] { {},
      { RepositoryFilePermission.READ, RepositoryFilePermission.WRITE, RepositoryFilePermission.DELETE } } ) {
      user( Set.of(), permissions );
      assertRefused( changes() );
      assertRefused( reads() );
    }
  }

  @Test
  public void whoeverManagesDataSourcesStillNeedsTheModelsPermission() throws Exception {
    user( Set.of( DataSourceFiles.MANAGE_DATA_SOURCES ), RepositoryFilePermission.READ );
    assertRefused( changes() );
    // a refused import ends its log, so the thread's next one has its own
    assertTrue( importFile( "/home/someone", "schema.xml" ).getEntity().toString().contains( "Start Import Job" ) );
    user( Set.of( DataSourceFiles.MANAGE_DATA_SOURCES ) );
    assertRefused( changes() );
    assertRefused( reads() );
  }

  @Test
  public void withBothItWorks() throws Exception {
    user( Set.of( DataSourceFiles.MANAGE_DATA_SOURCES ), RepositoryFilePermission.READ, RepositoryFilePermission.WRITE,
      RepositoryFilePermission.DELETE );
    assertEquals( 200, importFile( MODEL, "schema.xml" ).getStatus() );
    assertEquals( 200, new FileResource().doDeleteFiles( MODEL ).getStatus() );
    // but the folder of all models takes an administrator
    assertEquals( 403, new FileResource().doDeleteFiles( "/etc/mondrian" ).getStatus() );
    user( Set.of( AdministerSecurityAction.NAME ), RepositoryFilePermission.values() );
    assertEquals( 200, new FileResource().doDeleteFiles( "/etc/mondrian" ).getStatus() );
  }

  @Test
  public void otherFilesAreNotAffected() throws Exception {
    user( Set.of() );
    file( "/home/someone/schema.xml", false );
    assertEquals( 200, importFile( "/home/someone", "schema.xml" ).getStatus() );
    assertEquals( 200, new FileResource().doDeleteFiles( "/home/someone/schema.xml" ).getStatus() );
    file( "/etc/mondrian-notes", false );
    assertEquals( 200, new FileResource().doDeleteFiles( "/etc/mondrian-notes" ).getStatus() );
  }

  @Test
  public void annotationsThatComeWithAModelGoByTheModelsPermission() throws Exception {
    IPlatformImporter importer = PentahoSystem.get( IPlatformImporter.class );
    Route annotations = () -> {
      importer.importFile( new RepositoryFileImportBundle.Builder().input( content() ).path( MODEL )
        .name( "annotations.xml" ).charSet( "UTF-8" ).overwriteFile( true ).mime( "text/xml" )
        .withParam( "domain-id", "Ref" ).build() );
      return null;
    };
    user( Set.of(), RepositoryFilePermission.WRITE, RepositoryFilePermission.DELETE );
    annotations.call();
    user( Set.of(), RepositoryFilePermission.READ );
    assertThrows( PlatformImportException.class, annotations::call );
  }

  @Test
  public void aClosedModelIsNotListed() {
    file( "/etc/mondrian/Open", true );
    RepositoryFile models = repository.getFile( "/etc/mondrian" );
    RepositoryFile closed = repository.getFile( MODEL );
    RepositoryFile open = repository.getFile( "/etc/mondrian/Open" );
    when( repository.getChildren( any( RepositoryRequest.class ) ) ).thenReturn( List.of( closed, open ) );
    when( repository.getTree( any( RepositoryRequest.class ) ) ).thenAnswer( call -> new RepositoryFileTree( repository.getFile( "/etc" ), List.of(
      new RepositoryFileTree( models, List.of( new RepositoryFileTree( closed, List.of() ), new RepositoryFileTree( open, List.of() ) ) ) ) ) );
    DefaultUnifiedRepositoryJaxwsWebService service = new DefaultUnifiedRepositoryJaxwsWebService( repository );

    user( Set.of() );
    assertEquals( List.of( "Open" ), names( service.getChildren( "/etc/mondrian" ) ) );
    assertEquals( List.of( "Open" ), modelsIn( service.getTree( "/etc", -1, null, true ) ) );
    assertNull( service.getFileById( MODEL ) );
    assertNull( service.getFileById( MODEL + "/schema.xml" ) );
    assertThrows( DataSourceFileRefusedException.class, () -> service.getAcl( MODEL ) );
    assertThrows( DataSourceFileRefusedException.class, () -> service.getVersionSummaries( MODEL ) );

    user( Set.of(), RepositoryFilePermission.READ );
    assertEquals( List.of( "Ref", "Open" ), names( service.getChildren( "/etc/mondrian" ) ) );
    assertEquals( List.of( "Ref", "Open" ), modelsIn( service.getTree( "/etc", -1, null, true ) ) );
    assertEquals( MODEL, service.getFileById( MODEL ).getPath() );
  }

  private static List<String> names( List<RepositoryFileDto> files ) {
    return files.stream().map( RepositoryFileDto::getName ).toList();
  }

  private static List<String> modelsIn( RepositoryFileTreeDto etc ) {
    return etc.getChildren().get( 0 ).getChildren().stream().map( model -> model.getFile().getName() ).toList();
  }
}
