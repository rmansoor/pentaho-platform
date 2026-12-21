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

package org.pentaho.platform.plugin.action.mondrian.catalog;

import jakarta.ws.rs.core.Response;
import org.glassfish.jersey.media.multipart.FormDataContentDisposition;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.mimetype.IMimeType;
import org.pentaho.platform.api.mimetype.IPlatformMimeResolver;
import org.pentaho.platform.api.repository2.unified.Converter;
import org.pentaho.platform.api.repository2.unified.IPlatformImportBundle;
import org.pentaho.platform.api.repository2.unified.IRepositoryContentConverterHandler;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.core.mimetype.MimeType;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.plugin.services.importer.IPlatformImporter;
import org.pentaho.platform.plugin.services.importer.IPlatformImportHandler;
import org.pentaho.platform.plugin.services.importer.MondrianImportHandler;
import org.pentaho.platform.plugin.services.importer.NameBaseMimeResolver;
import org.pentaho.platform.plugin.services.importer.PentahoPlatformImporter;
import org.pentaho.platform.plugin.services.importer.SolutionImportHandler;
import org.pentaho.platform.plugin.services.importexport.ImportSession;
import org.pentaho.platform.plugin.services.importexport.Log4JRepositoryImportLogger;
import org.pentaho.platform.plugin.services.importexport.legacy.MondrianCatalogRepositoryHelper;
import org.pentaho.platform.web.http.api.resources.RepositoryImportResource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A zip with an analysis model that the user may not replace, through the import address and the real importer, zip
 * handler, model handler and catalog helper. The repository is a mock.
 */
public class RefusedModelImportTest {
  private static final String REFUSED =
    "You may replace the analysis model Closed only with permission to change and delete it.";
  private static final String MODEL = "<ExportManifestMondrian file=\"_datasources/analysis/%1$s/schema.xml\">"
    + "<catalogName>%1$s</catalogName>"
    + "<xmlaEnabled>false</xmlaEnabled><parameters><entries><entry key=\"DataSource\" value=\"SampleData\"/></entries>"
    + "</parameters><annotationsFile>_datasources/analysis/%1$s/annotations.xml</annotationsFile></ExportManifestMondrian>";

  private final MondrianCatalogRepositoryHelper models = mock( MondrianCatalogRepositoryHelper.class );
  /** What was imported: the models by name, and every other file by its path. */
  private final List<String> imported = new ArrayList<>();
  private final Log4JRepositoryImportLogger log = new Log4JRepositoryImportLogger();

  @Before
  public void setUp() throws Exception {
    PentahoSystem.clearObjectFactory();
    PentahoSessionHolder.setSession( new StandaloneSession( "someone" ) );
    ISecurityHelper security = mock( ISecurityHelper.class );
    when( security.runAsSystem( any() ) ).thenAnswer( call -> ( (Callable<?>) call.getArgument( 0 ) ).call() );
    SecurityHelper.setMockInstance( security );
    IUnifiedRepository files = mock( IUnifiedRepository.class );
    when( files.getReservedChars() ).thenReturn( List.of( '/', '\\' ) );
    PentahoSystem.registerObject( files );
    when( models.getMondrianCatalogFile( "Closed" ) ).thenReturn( mock( RepositoryFile.class ) );

    MondrianCatalogHelper catalogs = new MondrianCatalogHelper( false, null, null, files, null ) {
      @Override
      synchronized void initIfNotFullyLoaded( IPentahoSession session ) {
      }

      @Override
      protected boolean catalogExists( MondrianCatalog catalog, IPentahoSession session ) {
        return "Closed".equals( catalog.getName() );
      }

      @Override
      protected List<MondrianCatalog> getCatalogs( IPentahoSession session ) {
        return new ArrayList<>();
      }

      @Override
      protected synchronized MondrianCatalogRepositoryHelper getMondrianCatalogRepositoryHelper() {
        return models;
      }

      @Override
      protected boolean hasAccess( MondrianCatalog catalog, RepositoryFilePermission permission ) {
        return permission == RepositoryFilePermission.READ;
      }

      @Override
      public synchronized void addCatalog( InputStream schema, MondrianCatalog catalog, boolean overwrite,
                                           RepositoryFileAcl acl, IPentahoSession session ) {
        if ( "Closed".equals( catalog.getName() ) ) {
          super.addCatalog( schema, catalog, overwrite, acl, session );
        }
        imported.add( "model " + catalog.getName() );
      }

      @Override
      public void reInit( IPentahoSession session ) {
      }
    };
    PentahoSystem.registerObject( catalogs, IMondrianCatalogService.class );

    NameBaseMimeResolver types = new NameBaseMimeResolver();
    MimeType zip = new MimeType( "application/vnd.pentaho.solution-repository", "zip" );
    MimeType model = new MimeType( "application/vnd.pentaho.mondrian+xml", "mondrian+xml" );
    MimeType xml = new MimeType( "text/xml", "xml" );
    MimeType text = new MimeType( "text/plain", "txt" );
    // only types with a converter are taken from a zip
    for ( MimeType type : List.of( zip, model, xml, text ) ) {
      type.setConverter( mock( Converter.class ) );
      types.addMimeType( type );
    }
    PentahoSystem.registerObject( types, IPlatformMimeResolver.class );

    PentahoPlatformImporter importer = new PentahoPlatformImporter(
      List.of( new SolutionImportHandler( List.of( zip ) ), new MondrianImportHandler( List.of( model ), catalogs ) ),
      mock( IRepositoryContentConverterHandler.class ) );
    importer.setDefaultHandler( new IPlatformImportHandler() {
      @Override
      public void importFile( IPlatformImportBundle file ) {
        imported.add( file.getPath() + "/" + file.getName() );
      }

      @Override
      public List<IMimeType> getMimeTypes() {
        return List.of();
      }
    } );
    importer.setRepositoryImportLogger( log );
    PentahoSystem.registerObject( importer, IPlatformImporter.class );
    PentahoSystem.registerObject( mock( IScheduler.class ), IScheduler.class ); // reading a manifest asks for one
    ImportSession.iPlatformImporter = importer;
    ImportSession.clearSession();
  }

  @After
  public void tearDown() {
    SecurityHelper.setMockInstance( null );
    ImportSession.iPlatformImporter = null;
    ImportSession.clearSession();
    PentahoSessionHolder.removeSession();
    PentahoSystem.clearObjectFactory();
  }

  private static byte[] zip( String... names ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipOutputStream zip = new ZipOutputStream( out ) ) {
      for ( String name : names ) {
        zip.putNextEntry( new ZipEntry( name ) );
        zip.write( ( name.equals( "exportManifest.xml" )
          ? "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
          + "<ns2:ExportManifest xmlns:ns2=\"http://www.pentaho.com/schema/\"><ExportManifestInformation rootFolder=\"/\" "
          + "manifestVersion=\"2\"/>" + String.format( MODEL, "Closed" ) + String.format( MODEL, "Open" )
          + "</ns2:ExportManifest>" : "<Schema name=\"x\"/>" ).getBytes( StandardCharsets.UTF_8 ) );
        zip.closeEntry();
      }
    }
    return out.toByteArray();
  }

  private Response send( String level, String... names ) throws Exception {
    return new RepositoryImportResource() {
      @Override
      protected void clearBowlCache() {
      }

      @Override
      protected void validateImportAccess( String folder ) {
      }
    }.doPostImport( "/public", new ByteArrayInputStream( zip( names ) ), "true", "false", "false", "true", "UTF-8",
      level, mock( FormDataContentDisposition.class ), "models.zip" );
  }

  private static final String[] ZIP = { "exportManifest.xml", "readme.txt",
    // the annotations of a model may come before its schema
    "_datasources/analysis/Closed/annotations.xml", "_datasources/analysis/Closed/schema.xml",
    "_datasources/analysis/Open/annotations.xml", "_datasources/analysis/Open/schema.xml" };

  @Test
  public void theLogNamesTheRefusedModelAndTheRestIsImported() throws Exception {
    for ( String level : new String[] { "ERROR", "FATAL", "OFF" } ) {
      imported.clear();
      Response answer = send( level, ZIP );
      String page = String.valueOf( answer.getEntity() );
      assertEquals( 200, answer.getStatus() );
      assertEquals( level + ": one line for it in " + page, 2, page.split( REFUSED, -1 ).length );
      assertFalse( "no stack trace", page.contains( "PlatformImportException" ) );
      assertEquals( List.of( "/public/readme.txt", "model Open", "/etc/mondrian/Open/annotations.xml" ),
        imported.stream().map( f -> f.replace( "//", "/" ) ).toList() );
    }
    verify( models, never() ).addHostedCatalog( any(), any(), any() );
  }

  @Test
  public void aRefusedModelIsntCountedAsImported() throws Exception {
    log.setPerformingRestore( true );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    log.startJob( out, "/", org.apache.logging.log4j.Level.INFO );
    IPlatformImporter importer = PentahoSystem.get( IPlatformImporter.class );
    importer.importFile( new org.pentaho.platform.plugin.services.importer.RepositoryFileImportBundle.Builder()
      .input( new ByteArrayInputStream( zip( ZIP ) ) ).charSet( "UTF-8" ).path( "/public" ).name( "models.zip" )
      .mime( "application/vnd.pentaho.solution-repository" ).overwriteFile( true ).build() );
    log.endJob();
    String page = out.toString( StandardCharsets.UTF_8 );
    assertEquals( page, 2, page.split( REFUSED, -1 ).length );
    assertEquals( page, 2, page.split( "Successfully restored \\[ 1 \\] out of \\[ 2 \\] DataSource", -1 ).length );
  }
}
