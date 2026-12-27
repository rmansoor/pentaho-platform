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



package org.pentaho.platform.plugin.services.importer;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import com.crosswalkdata.helix.reporting.pending.PendingReportInfo;
import com.crosswalkdata.helix.reporting.pending.PendingReportInfoSystemListener;
import org.apache.commons.io.IOUtils;
import org.pentaho.platform.repository.RepositoryFilenameUtils;
import org.pentaho.helix.engines.reporting.ReportInfo;
import org.pentaho.helix.engines.reporting.ReportingException;
import org.pentaho.helix.engines.reporting.ReportingService;
import org.pentaho.platform.api.mimetype.IMimeType;
import org.pentaho.platform.api.repository2.unified.IPlatformImportBundle;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.engine.core.system.PentahoSystem;

/**
 * This is a special handler that will extract the title and description from the meta.xml - uses the parent class s to
 * do the rest of the lifting. (changes to importexport.xml application/prpt) to use this class
 *
 * @author tband Apr 2013 [BIServer 5499]
 */
public class PRPTImportHandler extends RepositoryFileImportFileHandler implements IPlatformImportHandler {

  /**
   * The notice for a report imported on a server without the Reporting plugin (design rule 8): the file is stored, with
   * its file name as title and no description, and it shows "needs the Reporting plugin" like any report there.
   */
  public static final String NEEDS_REPORTING_PLUGIN = "Imported. This report needs the Reporting plugin to open. "
    + "Install it from the Plugin Manager (administrators), or ask your administrator to.";

  public PRPTImportHandler( List<IMimeType> mimeTypes ) {
    super( mimeTypes );
  }

  @Override
  public void importFile( IPlatformImportBundle bundle ) throws PlatformImportException {
    RepositoryFileImportBundle importBundle = (RepositoryFileImportBundle) bundle;
    LocaleFilesProcessor localeFilesProcessor = new LocaleFilesProcessor();

    IPlatformImporter importer = PentahoSystem.get( IPlatformImporter.class );
    String fileName = importBundle.getName();

    String filePath =
        ( importBundle.getPath().equals( "/" ) || importBundle.getPath().equals( "\\" ) ) ? "" : importBundle.getPath();

    // If is locale file store it for later processing.
    // need to extract this from meta.xml
    try {
      // copy the inputstream first
      byte[] bytes = IOUtils.toByteArray( bundle.getInputStream() );
      InputStream bundleInputStream = new ByteArrayInputStream( bytes );
      // Process locale file from meta.xml.
      importBundle.setInputStream( bundleInputStream );

      ReportInfo reportInfo = extractMetaData( bytes );
      fillLocaleEntry( localeFilesProcessor, reportInfo, filePath, fileName, importBundle.getFile() );

      // The hidden property to be used is the one that comes from configuration (see BISERVER-14231)
      importBundle.setHidden( this.getMimeTypeMap().get( importBundle.getMimeType() ).isHidden() );

      super.importFile( importBundle );
      localeFilesProcessor.processLocaleFiles( importer );
      if ( reportInfo == null ) {
        noteForLater( filePath, fileName );
      }
    } catch ( Exception ex ) {
      throw new PlatformImportException( ex.getMessage(), ex );
    }
  }

  /**
   * The report was stored without the Reporting plugin, under its file name. Notes its file id, so that its title and
   * description are read at a later start with the plugin (CWBA-877). Whatever goes wrong here, the import has worked.
   */
  private void noteForLater( String folder, String fileName ) {
    try {
      // the path the stored file has, joined the way the parent class joins it
      RepositoryFile stored = getRepository().getFile( RepositoryFilenameUtils.concat( folder, fileName ) );
      if ( stored != null && stored.getId() != null ) {
        pendingReportInfo().record( stored.getId().toString() );
      }
    } catch ( Exception e ) {
      getLogger().warn( "The title of " + fileName + " will not be read when the Reporting plugin is installed: "
        + e.getMessage() );
    }
  }

  /** The reports that wait for the Reporting plugin; protected for the test. */
  protected PendingReportInfo pendingReportInfo() {
    return PendingReportInfoSystemListener.pending();
  }

  private void fillLocaleEntry( LocaleFilesProcessor localeFilesProcessor, ReportInfo reportInfo, String filePath,
                                String fileName, RepositoryFile rf ) throws IOException {
    if ( reportInfo == null ) {
      return; // no engine to read it: the file name stays the title
    }
    // make sure that empty strings and strings with only whitespace are not used as description or title.
    String description = blankToNull( reportInfo.description() );
    String title = blankToNull( reportInfo.title() );
    if ( title != null || description != null ) {
      localeFilesProcessor.createLocaleEntry( filePath, fileName, title, description, rf, new ByteArrayInputStream( "".getBytes() ) );
    }
  }

  private static String blankToNull( String text ) {
    return text == null || text.trim().isEmpty() ? null : text;
  }

  // keep it protected for test goal, we should not add any logic for this method such we just
  // incapsulate getting information from external class

  /**
   * Reads the report's title and description through the Reporting service (CWBA-876): this class names no engine
   * class. The unpacked-size limits ({@link PrptUnpackLimit}, CWBA-528) are checked first.
   *
   * @param bytes the report file
   * @return what the report says about itself; null when the Reporting service is not installed (the report is then
   *         imported without title and description)
   * @throws PlatformImportException if the report cannot be read, or if it is over the unpacked size limit
   */
  protected ReportInfo extractMetaData( byte[] bytes ) throws PlatformImportException {
    ReportingService service = PentahoSystem.get( ReportingService.class );
    if ( service == null ) {
      // no engine to read the file: store it as it is and say so; the import does not fail
      getLogger().warn( NEEDS_REPORTING_PLUGIN );
      return null;
    }
    // the engine unpacks the whole file into memory: bound that first (CWBA-528). The service checks again for its
    // other callers; this check keeps the import's own error, and its order, as they were.
    PrptUnpackLimit.check( bytes );
    try {
      return service.describe( new ByteArrayInputStream( bytes ) );
    } catch ( ReportingException e ) {
      if ( e.getCause() instanceof PlatformImportException ) {
        throw (PlatformImportException) e.getCause(); // the unpack limit's own error, with its status
      }
      throw new PlatformImportException( e.getMessage(), e );
    }
  }
}
