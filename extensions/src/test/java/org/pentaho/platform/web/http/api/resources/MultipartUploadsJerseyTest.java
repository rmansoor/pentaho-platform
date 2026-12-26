/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.api.resources;

import jakarta.ws.rs.Path;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.logging.log4j.Level;
import org.glassfish.jersey.client.ClientConfig;
import org.glassfish.jersey.media.multipart.FormDataMultiPart;
import org.glassfish.jersey.media.multipart.MultiPartFeature;
import org.glassfish.jersey.media.multipart.file.StreamDataBodyPart;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.test.JerseyTest;
import org.glassfish.jersey.test.TestProperties;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.stubbing.Answer;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoObjectFactory;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository2.unified.IPlatformImportBundle;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.action.mondrian.catalog.IMondrianCatalogService;
import org.pentaho.platform.plugin.services.importer.IPlatformImporter;
import org.pentaho.platform.api.mimetype.IPlatformMimeResolver;
import org.pentaho.platform.plugin.services.importer.PlatformImportException;
import org.pentaho.platform.plugin.services.importer.RepositoryFileImportBundle;
import org.pentaho.platform.plugin.services.importexport.IRepositoryImportLogger;
import org.pentaho.platform.web.http.api.resources.services.FileService;
import org.pentaho.platform.web.http.api.resources.services.RepositoryPublishService;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The multipart/form-data endpoints of the import, publish and restore resources, called over HTTP through Jersey 3's
 * multipart feature: the part names, the defaults of missing parts and the status codes are the ones 10.1 had.
 */
public class MultipartUploadsJerseyTest extends JerseyTest {

  // JerseyTest calls configure() from its constructor, so the collaborators are static
  private static final RepositoryPublishService publishService = mock( RepositoryPublishService.class );
  private static final FileService fileService = mock( FileService.class );

  private static final AtomicReference<RepositoryFileImportBundle> importedBundle = new AtomicReference<>();
  private static final AtomicReference<byte[]> importedBytes = new AtomicReference<>();
  private static final AtomicReference<Level> importLevel = new AtomicReference<>();
  private static final AtomicReference<byte[]> uploadedBytes = new AtomicReference<>();

  private IPentahoObjectFactory objectFactory;

  // per-request instances (AbstractJaxRSResource reads the request headers when it is injected), wired to the mocks
  @Path( "/repo/publish" )
  public static class Publish extends RepositoryPublishResource {
    public Publish() {
      repositoryPublishService = publishService;
    }

    @Override boolean invalidPath( String path ) {
      return false; // the reserved characters come from the repository web service
    }
  }

  @Path( "/repo/files/" )
  public static class Files extends FileResource {
    public Files() {
      fileService = MultipartUploadsJerseyTest.fileService;
    }
  }

  private static org.springframework.context.ApplicationContext emptySpringContext() {
    org.springframework.context.support.GenericApplicationContext context =
      new org.springframework.context.support.GenericApplicationContext();
    context.refresh();
    return context;
  }

  @Override
  protected Application configure() {
    forceSet( TestProperties.CONTAINER_PORT, "0" );
    return new ResourceConfig( Publish.class, Files.class, RepositoryImportResource.class )
      .register( MultiPartFeature.class )
      // no Spring context file in this test; give Jersey's Spring bridge an empty one
      .property( "contextConfig", emptySpringContext() );
  }

  @Override
  protected void configureClient( ClientConfig config ) {
    config.register( MultiPartFeature.class );
  }

  @Before
  public void prepare() throws Exception {
    reset( publishService, fileService );
    importedBundle.set( null );
    importedBytes.set( null );
    importLevel.set( null );
    uploadedBytes.set( null );

    PentahoSystem.init();
    IPentahoSession session = mock( IPentahoSession.class );
    when( session.getName() ).thenReturn( "sampleSession" );
    PentahoSessionHolder.setSession( session );

    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( nullable( String.class ) ) ).thenReturn( true );
    IPlatformMimeResolver mimeResolver = mock( IPlatformMimeResolver.class );
    when( mimeResolver.resolveMimeForFileName( anyString() ) ).thenReturn( "text/xml" );
    when( mimeResolver.resolveMimeForBundle( any() ) ).thenReturn( "text/xml" );
    IRepositoryImportLogger importLogger = mock( IRepositoryImportLogger.class );
    doAnswer( (Answer<Void>) inv -> {
      importLevel.set( inv.getArgument( 2 ) );
      return null;
    } ).when( importLogger ).startJob( any(), anyString(), any() );
    IPlatformImporter importer = mock( IPlatformImporter.class );
    when( importer.getRepositoryImportLogger() ).thenReturn( importLogger );
    doAnswer( (Answer<Void>) inv -> {
      IPlatformImportBundle bundle = inv.getArgument( 0 );
      importedBundle.set( (RepositoryFileImportBundle) bundle );
      importedBytes.set( bundle.getInputStream().readAllBytes() );
      return null;
    } ).when( importer ).importFile( any( IPlatformImportBundle.class ) );
    IMondrianCatalogService catalogService = mock( IMondrianCatalogService.class );

    objectFactory = mock( IPentahoObjectFactory.class );
    when( objectFactory.objectDefined( nullable( String.class ) ) ).thenReturn( true );
    when( objectFactory.get( any(), nullable( String.class ), nullable( IPentahoSession.class ) ) ).thenAnswer( inv -> {
      Class<?> type = inv.getArgument( 0 );
      if ( type.equals( IAuthorizationPolicy.class ) ) {
        return policy;
      } else if ( type.equals( IPlatformMimeResolver.class ) ) {
        return mimeResolver;
      } else if ( type.equals( IPlatformImporter.class ) ) {
        return importer;
      } else if ( type.equals( IMondrianCatalogService.class ) ) {
        return catalogService;
      }
      return null;
    } );
    PentahoSystem.registerObjectFactory( objectFactory );
  }

  @After
  public void cleanUp() {
    PentahoSystem.deregisterObjectFactory( objectFactory );
    PentahoSystem.shutdown();
  }

  private static StreamDataBodyPart filePart( String fileName, String content ) {
    return new StreamDataBodyPart( "fileUpload",
      new ByteArrayInputStream( content.getBytes( StandardCharsets.UTF_8 ) ), fileName,
      MediaType.APPLICATION_OCTET_STREAM_TYPE );
  }

  private Response post( String path, FormDataMultiPart form ) {
    return target( path ).request().post( Entity.entity( form, form.getMediaType() ) );
  }

  // ---- import

  @Test
  public void importFilePartAndTextPartsReachTheImporter() throws Exception {
    FormDataMultiPart form = new FormDataMultiPart()
      .field( "importDir", "/home/admin" ).field( "overwriteFile", "false" )
      .field( "overwriteAclPermissions", "true" ).field( "applyAclPermissions", "true" )
      .field( "retainOwnership", "false" ).field( "charSet", "ISO-8859-1" ).field( "logLevel", "WARN" );
    form.bodyPart( filePart( "report.xml", "<a/>" ) );
    Response response = post( "repo/files/import", form );

    assertEquals( 200, response.getStatus() );
    RepositoryFileImportBundle bundle = importedBundle.get();
    assertNotNull( bundle );
    assertEquals( "<a/>", new String( importedBytes.get(), StandardCharsets.UTF_8 ) );
    assertEquals( "report.xml", bundle.getName() );
    assertEquals( "/home/admin", bundle.getPath() );
    assertEquals( "ISO-8859-1", bundle.getCharSet() );
    assertEquals( false, bundle.isOverwriteInRepository() );
    assertEquals( true, bundle.isOverwriteAclSettings() );
    assertEquals( Level.WARN, importLevel.get() );
  }

  @Test
  public void importNonAsciiFileNameArrivesThroughFileNameOverride() throws Exception {
    String name = "r\u00e9sum\u00e9-\u0442\u0435\u0441\u0442.xml";
    FormDataMultiPart form = new FormDataMultiPart().field( "importDir", "/home/admin" )
      .field( "fileNameOverride", name );
    form.bodyPart( filePart( "ignored.xml", "<a/>" ) );
    Response response = post( "repo/files/import", form );

    assertEquals( 200, response.getStatus() );
    assertEquals( name, importedBundle.get().getName() );
  }

  @Test
  public void importMissingOptionalFieldsGetTheDefaults() throws Exception {
    FormDataMultiPart form = new FormDataMultiPart().field( "importDir", "/home/admin" );
    form.bodyPart( filePart( "report.xml", "<a/>" ) );
    Response response = post( "repo/files/import", form );

    assertEquals( 200, response.getStatus() );
    RepositoryFileImportBundle bundle = importedBundle.get();
    assertEquals( "report.xml", bundle.getName() );
    assertEquals( "UTF-8", bundle.getCharSet() );
    assertEquals( true, bundle.isOverwriteInRepository() );
    assertEquals( false, bundle.isOverwriteAclSettings() );
    assertEquals( false, bundle.isApplyAclSettings() );
    assertEquals( Level.ERROR, importLevel.get() );
  }

  @Test
  public void importMissingFilePartIsAServerError() {
    Response response = post( "repo/files/import", new FormDataMultiPart().field( "importDir", "/home/admin" ) );

    assertEquals( 500, response.getStatus() );
    assertNull( importedBundle.get() );
  }

  // ---- publish

  @Test
  public void publishFileWithOverwriteFlagReachesTheService() throws Exception {
    doAnswer( (Answer<Void>) inv -> {
      uploadedBytes.set( ( (InputStream) inv.getArgument( 1 ) ).readAllBytes() );
      return null;
    } ).when( publishService ).writeFile( anyString(), any( InputStream.class ), any( Boolean.class ) );
    FormDataMultiPart form = new FormDataMultiPart().field( "importPath", "/public/a.xml" )
      .field( "overwriteFile", "true" );
    form.bodyPart( filePart( "a.xml", "<a/>" ) );
    Response response = post( "repo/publish/publishfile", form );

    assertEquals( 200, response.getStatus() );
    assertEquals( "SUCCESS", response.readEntity( String.class ) );
    verify( publishService ).writeFile( eq( "/public/a.xml" ), any( InputStream.class ), eq( true ) );
    assertEquals( "<a/>", new String( uploadedBytes.get(), StandardCharsets.UTF_8 ) );
  }

  @Test
  public void publishFileWithEncodedNameDecodesThePathAndKeepsTheFlag() throws Exception {
    FormDataMultiPart form = new FormDataMultiPart()
      .field( "importPath", java.net.URLEncoder.encode( "/public/\u00fcber.xml", "UTF-8" ) )
      .field( "overwriteFile", "false" );
    form.bodyPart( filePart( "ignored.xml", "<a/>" ) );
    Response response = post( "repo/publish/file", form );

    assertEquals( 200, response.getStatus() );
    org.mockito.ArgumentCaptor<Optional<Properties>> captor = org.mockito.ArgumentCaptor.forClass( Optional.class );
    verify( publishService ).publishFile( eq( "/public/\u00fcber.xml" ), any( InputStream.class ), captor.capture() );
    assertEquals( "false", captor.getValue().get().getProperty( "overwriteFile" ) );
  }

  @Test
  public void publishFileWithOptionsReadsThePropertiesPart() throws Exception {
    Properties options = new Properties();
    options.setProperty( "overwriteFile", "false" );
    options.setProperty( "hidden", "true" );
    ByteArrayOutputStream xml = new ByteArrayOutputStream();
    options.storeToXML( xml, null );
    FormDataMultiPart form = new FormDataMultiPart().field( "importPath", "%2Fpublic%2Fa.xml" )
      .field( "properties", xml.toString( StandardCharsets.UTF_8 ) );
    form.bodyPart( filePart( "a.xml", "<a/>" ) );
    Response response = post( "repo/publish/fileWithOptions", form );

    assertEquals( 200, response.getStatus() );
    org.mockito.ArgumentCaptor<Optional<Properties>> captor = org.mockito.ArgumentCaptor.forClass( Optional.class );
    verify( publishService ).publishFile( eq( "/public/a.xml" ), any( InputStream.class ), captor.capture() );
    assertEquals( "false", captor.getValue().get().getProperty( "overwriteFile" ) );
    assertEquals( "true", captor.getValue().get().getProperty( "hidden" ) );
  }

  @Test
  public void publishRefusedAndFailedStatusesAreKept() throws Exception {
    doAnswer( inv -> {
      throw new org.pentaho.platform.api.engine.PentahoAccessControlException( "no" );
    } ).when( publishService ).writeFile( anyString(), any( InputStream.class ), any( Boolean.class ) );
    FormDataMultiPart form = new FormDataMultiPart().field( "importPath", "/public/a.xml" )
      .field( "overwriteFile", "true" );
    form.bodyPart( filePart( "a.xml", "<a/>" ) );
    assertEquals( 401, post( "repo/publish/publishfile", form ).getStatus() );

    reset( publishService );
    doAnswer( inv -> {
      throw new PlatformImportException( "bad", PlatformImportException.PUBLISH_GENERAL_ERROR );
    } ).when( publishService ).writeFile( anyString(), any( InputStream.class ), any( Boolean.class ) );
    FormDataMultiPart form2 = new FormDataMultiPart().field( "importPath", "/public/a.xml" )
      .field( "overwriteFile", "true" );
    form2.bodyPart( filePart( "a.xml", "<a/>" ) );
    assertEquals( 412, post( "repo/publish/publishfile", form2 ).getStatus() );
  }

  @Test
  public void publishMissingOverwriteFlagIsNull() throws Exception {
    FormDataMultiPart form = new FormDataMultiPart().field( "importPath", "/public/a.xml" );
    form.bodyPart( filePart( "a.xml", "<a/>" ) );
    Response response = post( "repo/publish/publishfile", form );

    assertEquals( 200, response.getStatus() );
    verify( publishService ).writeFile( eq( "/public/a.xml" ), any( InputStream.class ), eq( (Boolean) null ) );
  }

  // ---- FileResource

  @Test
  public void systemRestorePartsReachTheService() throws Exception {
    doAnswer( (Answer<Void>) inv -> {
      uploadedBytes.set( ( (InputStream) inv.getArgument( 0 ) ).readAllBytes() );
      return null;
    } ).when( fileService ).systemRestore( any( InputStream.class ), anyString(), anyString(), anyString() );
    FormDataMultiPart form = new FormDataMultiPart().field( "overwriteFile", "true" )
      .field( "applyAclSettings", "false" ).field( "overwriteAclSettings", "true" );
    form.bodyPart( filePart( "backup.zip", "zipdata" ) );
    Response response = post( "repo/files/systemRestore", form );

    assertEquals( 200, response.getStatus() );
    verify( fileService ).systemRestore( any( InputStream.class ), eq( "true" ), eq( "false" ), eq( "true" ) );
    assertEquals( "zipdata", new String( uploadedBytes.get(), StandardCharsets.UTF_8 ) );
  }

  @Test
  public void systemRestoreStatusesAreKept() throws Exception {
    doAnswer( inv -> {
      throw new SecurityException( "no" );
    } ).when( fileService ).systemRestore( any(), any(), any(), any() );
    FormDataMultiPart form = new FormDataMultiPart().field( "overwriteFile", "true" );
    form.bodyPart( filePart( "backup.zip", "zipdata" ) );
    assertEquals( 403, post( "repo/files/systemRestore", form ).getStatus() );

    reset( fileService );
    doAnswer( inv -> {
      throw new PlatformImportException( "bad" );
    } ).when( fileService ).systemRestore( any(), any(), any(), any() );
    FormDataMultiPart form2 = new FormDataMultiPart().field( "overwriteFile", "true" );
    form2.bodyPart( filePart( "backup.zip", "zipdata" ) );
    assertEquals( 500, post( "repo/files/systemRestore", form2 ).getStatus() );
  }
}
