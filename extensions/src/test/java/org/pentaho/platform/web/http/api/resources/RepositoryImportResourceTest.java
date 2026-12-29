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

import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.glassfish.jersey.media.multipart.FormDataBodyPart;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentMatcher;
import org.mockito.MockedStatic;
import org.mockito.stubbing.Answer;
import org.pentaho.metadata.repository.DomainAlreadyExistsException;
import org.pentaho.metadata.repository.DomainIdNullException;
import org.pentaho.metadata.repository.DomainStorageException;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoObjectFactory;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ObjectFactoryException;
import org.pentaho.platform.api.engine.PentahoAccessControlException;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.mt.ITenantedPrincipleNameResolver;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.importexport.IRepositoryImportLogger;
import org.pentaho.platform.plugin.services.importexport.ImportSession;
import org.pentaho.platform.plugin.services.importexport.exportManifest.ExportManifest;
import org.pentaho.platform.plugin.action.mondrian.catalog.IMondrianCatalogService;
import org.pentaho.platform.plugin.action.mondrian.catalog.MondrianCatalogHelper;
import org.pentaho.platform.api.repository2.unified.IPlatformImportBundle;
import org.pentaho.platform.plugin.services.importer.NameBaseMimeResolver;
import org.pentaho.platform.plugin.services.importer.PentahoPlatformImporter;
import org.pentaho.platform.plugin.services.importer.PlatformImportException;
import org.pentaho.platform.plugin.services.importer.SolutionImportHandler;

import org.glassfish.jersey.media.multipart.FormDataContentDisposition;
import org.pentaho.platform.web.http.api.resources.utils.SystemUtils;

public class RepositoryImportResourceTest {
  private static final String REAL_USER = "testUser";
  private static final String IMPORT_DIR = "/home/" + REAL_USER;
  private IAuthorizationPolicy policy;
  private ITenantedPrincipleNameResolver resolver;
  private IPentahoObjectFactory pentahoObjectFactory;
  private NameBaseMimeResolver iPlatformMimeResolver;
  private IRepositoryImportLogger iRepositoryImportLogger;
  private IMondrianCatalogService catalogService;
  private SolutionImportHandler handler;
  private PentahoPlatformImporter importer;
  @Before
  public void setUp() throws ObjectFactoryException, PlatformImportException, DomainIdNullException, DomainAlreadyExistsException, DomainStorageException, IOException {
    PentahoSystem.init();
    IPentahoSession session = mock( IPentahoSession.class );
    doReturn( "sampleSession" ).when( session ).getName();
    PentahoSessionHolder.setSession( session );
    handler = mock( SolutionImportHandler.class );
    importer = mock( PentahoPlatformImporter.class );
    policy = mock( IAuthorizationPolicy.class );
    ITenant tenat = mock( ITenant.class );
    resolver = mock( ITenantedPrincipleNameResolver.class );
    doReturn( tenat ).when( resolver ).getTenant( nullable( String.class ) );
    doReturn( REAL_USER ).when( resolver ).getPrincipleName( nullable( String.class ) );
    pentahoObjectFactory = mock( IPentahoObjectFactory.class );
    iPlatformMimeResolver = mock( NameBaseMimeResolver.class );
    iRepositoryImportLogger = mock( IRepositoryImportLogger.class );
    catalogService = mock( MondrianCatalogHelper.class );
    doReturn( "xml" ).when( iPlatformMimeResolver ).resolveMimeForFileName( "" );
    doReturn( iRepositoryImportLogger ).when( importer ).getRepositoryImportLogger();
    //for calling importFile in RepositoryImportResource
    doAnswer(
      (Answer<Void>) invocation -> {
        handler.importFile( any( IPlatformImportBundle.class ) );
        return null;
      } ).when( importer ).importFile( any( IPlatformImportBundle.class ) );
    //for calling importFile in PentahoPlatformImporter
    doAnswer(
      (Answer<Void>) invocation -> {
        handler.getImportSession();
        return null;
      } ).when( handler ).importFile( any( IPlatformImportBundle.class ) );
    //for calling getImportSession in SolutionImportHandler
    doAnswer(
      (Answer<Void>) invocation -> {
        ImportSession importsession = ImportSession.getSession();
        importsession.setManifest( mock( ExportManifest.class ) );
        return null;
      } ).when( handler ).getImportSession();

    when( pentahoObjectFactory.objectDefined( nullable( String.class ) ) ).thenReturn( true );
    when( pentahoObjectFactory.get( this.anyClass(), nullable( String.class ), any( IPentahoSession.class ) ) ).thenAnswer(
      invocation -> {
        if ( invocation.getArguments()[0].equals( IAuthorizationPolicy.class ) ) {
          return policy;
        }
        if ( invocation.getArguments()[0].equals( ITenantedPrincipleNameResolver.class ) ) {
          return resolver;
        }
        if ( invocation.getArguments()[0].equals( IMondrianCatalogService.class ) ) {
          return catalogService;
        }
        return null;
      } );

    PentahoSystem.registerObjectFactory( pentahoObjectFactory );
    PentahoSystem.registerObject( iPlatformMimeResolver );
    PentahoSystem.registerObject( iRepositoryImportLogger );
    PentahoSystem.registerObject( catalogService );
    PentahoSystem.registerObject( handler );
    PentahoSystem.registerObject( importer );
  }

  @After
  public void tearDown() {
    PentahoSystem.deregisterObjectFactory( pentahoObjectFactory );
    PentahoSystem.shutdown();
  }

  /** CWBA-1019: the upload dialog lists what an import accepts. */
  @Test
  public void testGetExtensions() throws Exception {
    doReturn( new java.util.TreeSet<>( java.util.Set.of( "prpt", "ktr", "zip" ) ) ).when( iPlatformMimeResolver ).getExtensions();
    jakarta.ws.rs.core.Response response = new RepositoryImportResource().getExtensions();
    org.junit.Assert.assertEquals( 200, response.getStatus() );
    org.junit.Assert.assertEquals( "{\"extensions\":[\"ktr\",\"prpt\",\"zip\"]}", response.getEntity() );
  }

  @Test
  public void doPostImport() {
    RepositoryImportResource importResource = new RepositoryImportResource();
    InputStream mockInputStream = mock( InputStream.class );
    FormDataContentDisposition formDataContentDisposition =  mock( FormDataContentDisposition.class );
    when( policy.isAllowed( nullable( String.class ) ) ).thenAnswer( (Answer<Boolean>) invocation -> true );
    importResource.doPostImport( IMPORT_DIR, mockInputStream, "true", "true", "true", "true", "UTF-8", "WARN", formDataContentDisposition, "" );
    Assert.assertNull( ImportSession.getSession().getManifest()  );
  }

  @Test
  public void doPostImportMultipleFiles() {
    RepositoryImportResource importResource = new RepositoryImportResource();
    List<FormDataBodyPart> fileParts = new ArrayList<>();
    FormDataBodyPart mockInputStream1 = mock( FormDataBodyPart.class );
    FormDataBodyPart mockInputStream2 = mock( FormDataBodyPart.class );
    fileParts.add( mockInputStream1 );
    fileParts.add( mockInputStream2 );
    FormDataContentDisposition formDataContentDisposition =  mock( FormDataContentDisposition.class );
    when( policy.isAllowed( nullable( String.class ) ) ).thenAnswer( (Answer<Boolean>) invocation -> true );
    importResource.doPostImport( IMPORT_DIR, fileParts, "true", "true", "true", "true", "UTF-8", "WARN", formDataContentDisposition, "" );
    Assert.assertNull( ImportSession.getSession().getManifest()  );
  }

  private Class<?> anyClass() {
    return argThat( new AnyClassMatcher() );
  }
  private static class AnyClassMatcher implements ArgumentMatcher<Class<?>> {
    @Override
    public boolean matches( final Class<?> arg ) {
      return true;
    }
  }

  @Test
  public void validateImportAccess() throws PentahoAccessControlException {
    try ( MockedStatic<SystemUtils> systemUtils = mockStatic( SystemUtils.class ) ) {
      systemUtils.when( () -> SystemUtils.canUpload( anyString(), anyBoolean() ) ).thenReturn( true );

      RepositoryImportResource importResource = new RepositoryImportResource();

      try {
        importResource.validateImportAccess( "/mock/path/" );
      } catch ( IllegalArgumentException e ) {
        Assert.fail( "Should not throw exception" );
      }
    }
  }

  @Test
  public void validateImportAccess_throwsPentahoAccessControlException() {
    try ( MockedStatic<SystemUtils> systemUtils = mockStatic( SystemUtils.class ) ) {
      systemUtils.when( () -> SystemUtils.canUpload( anyString(), anyBoolean() ) ).thenReturn( false );

      RepositoryImportResource importResource = new RepositoryImportResource();

      Assert.assertThrows( PentahoAccessControlException.class,
        () -> importResource.validateImportAccess( "/mock/path/" ) );
    }
  }

  @Test
  public void doPostImportClearsBowlCacheBeforeImport() {
    RepositoryImportResource importResource = spy( new RepositoryImportResource() );
    doNothing().when( importResource ).clearBowlCache();
    InputStream mockInputStream = mock( InputStream.class );
    FormDataContentDisposition formDataContentDisposition = mock( FormDataContentDisposition.class );
    when( policy.isAllowed( nullable( String.class ) ) ).thenAnswer( (Answer<Boolean>) invocation -> true );
    importResource.doPostImport( IMPORT_DIR, mockInputStream, "true", "true", "true", "true", "UTF-8", "WARN", formDataContentDisposition, "" );
    verify( importResource ).clearBowlCache();
  }

  /** CWBA-699: without fileNameOverride the uploaded file's own name is used; a request that names no file gets a 400, not a 500. */
  @Test
  public void fileNamesWithoutAnOverride() throws Exception {
    FormDataContentDisposition named = mock( FormDataContentDisposition.class );
    when( named.getFileName() ).thenReturn( "Sales 100%.prpt" );
    Assert.assertEquals( java.util.List.of( "Sales 100%.prpt" ), RepositoryImportResource.fileNames( null, named, 1, "UTF-8" ) );
    Assert.assertEquals( java.util.List.of( "Sales 100%.prpt" ), RepositoryImportResource.fileNames( " ", named, 1, "UTF-8" ) );
    // an override is URL-decoded, one name per file, as before
    Assert.assertEquals( java.util.List.of( "a b.prpt", "c.prpt" ), RepositoryImportResource.fileNames( "a%20b.prpt,c.prpt", named, 2, "UTF-8" ) );
    Assert.assertThrows( IllegalArgumentException.class, () -> RepositoryImportResource.fileNames( null, mock( FormDataContentDisposition.class ), 1, "UTF-8" ) );
    Assert.assertThrows( IllegalArgumentException.class, () -> RepositoryImportResource.fileNames( null, null, 1, "UTF-8" ) );
    Assert.assertThrows( IllegalArgumentException.class, () -> RepositoryImportResource.fileNames( null, named, 2, "UTF-8" ) );
    Assert.assertThrows( IllegalArgumentException.class, () -> RepositoryImportResource.fileNames( "a.prpt,b.prpt", named, 1, "UTF-8" ) );
    Assert.assertThrows( IllegalArgumentException.class, () -> RepositoryImportResource.fileNames( "a.prpt", named, 0, "UTF-8" ) );
  }

  @Test
  public void aFailedImportAnswersPlainText() throws Exception {
    when( policy.isAllowed( nullable( String.class ) ) ).thenAnswer( (Answer<Boolean>) invocation -> true );
    when( iPlatformMimeResolver.resolveMimeForFileName( "a.prpt" ) ).thenReturn( "text/prptmimetype" );
    // an unexpected failure while importing reaches the endpoint's last catch
    doThrow( new RuntimeException( "import failed" ) ).when( importer ).importFile( any() );
    FormDataContentDisposition named = mock( FormDataContentDisposition.class );
    when( named.getFileName() ).thenReturn( "a.prpt" );
    jakarta.ws.rs.core.Response got = new RepositoryImportResource().doPostImport( IMPORT_DIR, mock( InputStream.class ),
      "true", "true", "true", "true", "UTF-8", "WARN", named, null );
    Assert.assertEquals( 500, got.getStatus() );
    Assert.assertEquals( jakarta.ws.rs.core.MediaType.TEXT_PLAIN_TYPE, got.getMediaType() );
  }

  @Test
  public void anImportThatNamesNoFileIsABadRequest() {
    when( policy.isAllowed( nullable( String.class ) ) ).thenAnswer( (Answer<Boolean>) invocation -> true );
    RepositoryImportResource importResource = new RepositoryImportResource();
    InputStream upload = mock( InputStream.class );
    jakarta.ws.rs.core.Response got = importResource.doPostImport( IMPORT_DIR, upload, "true", "true", "true", "true", "UTF-8", "WARN", mock( FormDataContentDisposition.class ), null );
    Assert.assertEquals( 400, got.getStatus() );
  }
}
