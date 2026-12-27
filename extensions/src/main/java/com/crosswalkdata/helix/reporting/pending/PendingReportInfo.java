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

package com.crosswalkdata.helix.reporting.pending;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.helix.engines.reporting.ReportInfo;
import org.pentaho.helix.engines.reporting.ReportingService;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.plugin.services.importer.PrptUnpackLimit;
import org.pentaho.platform.security.tokens.SystemRunner;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The reports that were imported while the Reporting plugin was not installed, and still need their title and
 * description (CWBA-877, design rule 8). Such a report is stored under its file name; the importer notes its repository
 * file id here, and when the Reporting plugin is there at a later start, {@link #process} reads each report once and
 * writes what it says about itself, the way the importer does.
 *
 * <p>The list is a folder, {@value #FOLDER}, with one empty file per report, named by the report's file id. The
 * repository is shared by the nodes of a cluster, and listing a folder needs no walk of the repository's tree. The
 * folder is owned like /etc (by the repository's admin user), gives access to the Administrator role only, without
 * inherited entries, and everything here runs as the system user, so nobody else can add to the list or read it.
 *
 * <p>An entry is deleted after one attempt, whether the report was read or not, so a report that has no title, or that
 * cannot be read, is not read again at every start. Only an entry whose name is the file id of an existing {@code .prpt}
 * file is acted on; any other entry is dropped with a warning and the file it names is not touched.
 */
public class PendingReportInfo {

  /** The pending list: a folder under /etc. */
  public static final String FOLDER = "/etc/helix-report-info-pending";

  /** The most reports read at one start. */
  public static final int LIMIT = 1000;

  private static final String ETC = "/etc";
  private static final Pattern FILE_ID =
    Pattern.compile( "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}" );
  private static final Log logger = LogFactory.getLog( PendingReportInfo.class );

  /** What to do with the title and description read from a report (the importer's locale entry in production). */
  public interface Writer {
    void write( RepositoryFile report, String title, String description ) throws Exception;
  }

  /**
   * What one {@link #process} call did.
   *
   * @param read    the reports read (with or without a title)
   * @param dropped the entries dropped: not a file id, not a {@code .prpt} file, gone, or unreadable
   * @param pending the entries that wait for the next start (over the limit)
   */
  public record Result( int read, int dropped, int pending ) {
    @Override
    public String toString() {
      return read + " read, " + dropped + " dropped, " + pending + " still pending";
    }
  }

  private final Supplier<IUnifiedRepository> repository;
  private final SystemRunner system;
  private final Supplier<String> administrators;

  /**
   * @param repository     the repository
   * @param system         runs work as the system user
   * @param administrators the name of the Administrator role
   */
  public PendingReportInfo( Supplier<IUnifiedRepository> repository, SystemRunner system,
                            Supplier<String> administrators ) {
    this.repository = repository;
    this.system = system;
    this.administrators = administrators;
  }

  /**
   * Notes that a report needs its title and description when the Reporting plugin is there. A report that is already
   * noted stays noted once.
   *
   * @param fileId the repository file id of the stored report
   */
  public void record( String fileId ) throws Exception {
    if ( fileId == null || !FILE_ID.matcher( fileId ).matches() ) {
      throw new IllegalArgumentException( "not a repository file id: " + fileId );
    }
    system.run( () -> {
      IUnifiedRepository repo = repo();
      RepositoryFile folder = folder( repo );
      if ( repo.getFile( FOLDER + RepositoryFile.SEPARATOR + fileId ) == null ) {
        repo.createFile( folder.getId(), new RepositoryFile.Builder( fileId ).build(),
          new SimpleRepositoryFileData( new ByteArrayInputStream( new byte[ 0 ] ), "UTF-8", "text/plain" ), null );
      }
      return null;
    } );
  }

  /**
   * Reads up to {@code limit} of the noted reports through the Reporting service and writes what they say about
   * themselves. Every entry that was taken is deleted, whatever came of it. Does nothing when no report is noted.
   */
  public Result process( ReportingService service, Writer writer, int limit ) throws Exception {
    return system.run( () -> {
      IUnifiedRepository repo = repo();
      RepositoryFile folder = repo.getFile( FOLDER );
      if ( folder == null ) {
        return new Result( 0, 0, 0 );
      }
      List<RepositoryFile> entries = repo.getChildren( folder.getId() ).stream()
        .filter( e -> !e.isFolder() )
        .sorted( Comparator.comparing( RepositoryFile::getName ) ).toList();
      int taken = Math.min( limit, entries.size() );
      int read = 0;
      int dropped = 0;
      for ( RepositoryFile entry : entries.subList( 0, taken ) ) {
        try {
          if ( describe( repo, service, writer, entry.getName() ) ) {
            read++;
          } else {
            dropped++;
          }
        } catch ( Exception e ) {
          dropped++;
          logger.warn( "Report " + entry.getName() + " could not be read for its title: " + e.getMessage(), e );
        } finally {
          try {
            repo.deleteFile( entry.getId(), true, null );
          } catch ( Exception e ) {
            logger.warn( "Could not remove the entry " + entry.getName() + " of " + FOLDER + ": " + e.getMessage(), e );
          }
        }
      }
      return new Result( read, dropped, entries.size() - taken );
    } );
  }

  /** True when the report was read; false (the entry is dropped) when the name names no existing .prpt file. */
  private boolean describe( IUnifiedRepository repo, ReportingService service, Writer writer, String name )
    throws Exception {
    if ( !FILE_ID.matcher( name ).matches() ) {
      logger.warn( "Dropped the entry " + name + " of " + FOLDER + ": it is not a repository file id" );
      return false;
    }
    RepositoryFile report = repo.getFileById( name );
    if ( report == null || report.isFolder() || !report.getName().toLowerCase().endsWith( ".prpt" ) ) {
      logger.warn( "Dropped the entry " + name + " of " + FOLDER + ": it is not an existing .prpt file" );
      return false;
    }
    SimpleRepositoryFileData data = repo.getDataForRead( report.getId(), SimpleRepositoryFileData.class );
    byte[] bytes;
    try ( InputStream in = data.getInputStream() ) {
      bytes = in.readAllBytes();
    }
    PrptUnpackLimit.check( bytes ); // the importer's limits (CWBA-528)
    ReportInfo info = service.describe( new ByteArrayInputStream( bytes ) );
    String title = blankToNull( info == null ? null : info.title() );
    String description = blankToNull( info == null ? null : info.description() );
    if ( title != null || description != null ) {
      writer.write( report, title, description );
    }
    return true;
  }

  private static String blankToNull( String text ) {
    return text == null || text.trim().isEmpty() ? null : text;
  }

  private IUnifiedRepository repo() {
    IUnifiedRepository repo = repository.get();
    if ( repo == null ) {
      throw new IllegalStateException( "The repository is not available yet" );
    }
    return repo;
  }

  /**
   * The owner the repository gives its own system folders: the owner of /etc (the repository's admin user). Not the
   * Administrator role as owner: an owner is a user, and a user could be created with the role's name.
   */
  private static RepositoryFileSid ownerOf( IUnifiedRepository repo, RepositoryFile etc ) {
    RepositoryFileAcl etcAcl = repo.getAcl( etc.getId() );
    RepositoryFileSid owner = etcAcl == null ? null : etcAcl.getOwner();
    if ( owner == null || owner.getName() == null || owner.getName().isEmpty() ) {
      throw new IllegalStateException( ETC + " has no owner: the pending list is not made" );
    }
    return owner;
  }

  /** The pending folder, made when it isn't there yet: owned like /etc, for Administrators only, nothing inherited. */
  private RepositoryFile folder( IUnifiedRepository repo ) {
    RepositoryFile here = repo.getFile( FOLDER );
    if ( here != null ) {
      return here;
    }
    RepositoryFile etc = repo.getFile( ETC );
    if ( etc == null ) {
      throw new IllegalStateException( ETC + " is missing from the repository" );
    }
    RepositoryFileSid admins = new RepositoryFileSid( administrators.get(), RepositoryFileSid.Type.ROLE );
    RepositoryFileAcl acl = new RepositoryFileAcl.Builder( ownerOf( repo, etc ) ).entriesInheriting( false )
      .ace( admins, RepositoryFilePermission.ALL ).build();
    return repo.createFolder( etc.getId(),
      new RepositoryFile.Builder( FOLDER.substring( ETC.length() + 1 ) ).folder( true ).hidden( true ).build(), acl, null );
  }
}
