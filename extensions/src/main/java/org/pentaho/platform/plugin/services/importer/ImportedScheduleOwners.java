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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.scheduler2.IJobScheduleParam;
import org.pentaho.platform.api.scheduler2.IJobScheduleRequest;
import org.pentaho.platform.web.http.filters.ScheduleOutputFolderFilter;
import org.pentaho.platform.web.http.filters.ScheduleOutputFolderFilter.Folder;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Who imported schedules run as (CWBA-378). The scheduler plugin's import helper creates each schedule in
 * a manifest through the scheduler's Java API, as the owner the manifest names, without the checks the
 * scheduler's REST API has (CWBA-373). So, before the helper runs, the platform goes through the
 * manifest's schedules:
 * <ul>
 *   <li>An administrator (Administer Security) imports them as they are: a restore keeps its owners.</li>
 *   <li>Anyone else may import only schedules that run as themselves (or name no one, and so run as the
 *   importer). A schedule naming anyone else, or naming its owner ambiguously (another case, spaces,
 *   several values or several entries), is left out, with a warning in the import log; the rest import.
 *   Leaving it out, rather than making it run as the importer, never changes silently whose permissions
 *   a schedule uses.</li>
 *   <li>The importer's own schedules must be able to save their output: a folder they can't write to, or
 *   no Create Content, leaves the schedule out too, as when it is created in the console.</li>
 * </ul>
 * Each schedule kept is audited: who imported it, and who it runs as.
 */
public class ImportedScheduleOwners {
  private static final Log AUDIT = LogFactory.getLog( ImportedScheduleOwners.class );
  static final String ACTION_USER = "ActionAdapterQuartzJob-ActionUser";

  private final ScheduleOutputFolderFilter.Platform platform;

  public ImportedScheduleOwners() {
    this( new ScheduleOutputFolderFilter.PentahoPlatform() );
  }

  ImportedScheduleOwners( ScheduleOutputFolderFilter.Platform platform ) {
    this.platform = platform;
  }

  /**
   * Removes from {@code schedules} those the current user may not import, saying why in {@code importLog}.
   *
   * @return the sentences said, one per schedule left out
   */
  public List<String> vet( List<IJobScheduleRequest> schedules, Log importLog ) {
    List<String> refused = new ArrayList<>();
    if ( schedules == null || schedules.isEmpty() ) {
      return refused;
    }
    String me = platform.currentUser();
    boolean admin = platform.isAdministrator();
    for ( Iterator<IJobScheduleRequest> it = schedules.iterator(); it.hasNext(); ) {
      IJobScheduleRequest schedule = it.next();
      // a name goes into log lines: control characters (a line break could fake a line) are replaced
      String name = ScheduleOutputFolderFilter.clean( schedule.getJobName() );
      String problem;
      String owner = null;
      try {
        owner = owner( schedule );
        // CWBA-377: the import helper would send a cloud target to the owner's home: left out, for everyone
        problem = org.pentaho.platform.web.http.api.resources.CloudOutputStreamProvider.parseTarget( schedule.getOutputFile() ) != null
          ? "its output goes to a cloud connection, which an import can't set up yet; schedule it again in the console."
          : isConnectorTable( schedule.getOutputFile() )
          ? "its rows go to a connector table, which an import can't set up yet; schedule it again in the console."
          : admin ? null : problemFor( owner, me, schedule );
      } catch ( IllegalArgumentException e ) {
        problem = e.getMessage();
      }
      if ( problem != null ) {
        String sentence = "The schedule \"" + name + "\" wasn't imported: " + problem;
        refused.add( sentence );
        importLog.warn( sentence );
        AUDIT.warn( "Audit: " + me + " couldn't import schedule \"" + name + "\": " + problem );
        it.remove();
        continue;
      }
      if ( admin && owner != null && !owner.equals( me ) && !platform.userExists( owner ) ) {
        // a restore may name a directory or SSO user not known yet: imported as it is, but said
        String sentence = "The schedule \"" + name + "\" runs as " + ScheduleOutputFolderFilter.clean( owner )
          + ", who isn't a known user yet; it won't run until they are.";
        importLog.warn( sentence );
        AUDIT.warn( "Audit: " + me + ": " + sentence );
      }
      // the scheduler may still refuse it for its own reasons (its import helper logs those)
      AUDIT.info( "Audit: " + me + " is importing schedule \"" + name + "\" to run as "
        + ScheduleOutputFolderFilter.clean( owner != null ? owner : me ) );
    }
    return refused;
  }

  private String problemFor( String owner, String me, IJobScheduleRequest schedule ) {
    if ( owner != null && !owner.equals( me ) ) {
      return "it runs as " + owner + ", and only an administrator can import a schedule that runs as someone else.";
    }
    String folder = ScheduleOutputFolderFilter.folderOf( schedule.getOutputFile() );
    if ( folder == null ) {
      return null;
    }
    Folder state = platform.folder( folder, null );
    switch ( state ) {
      case WRITABLE:
        return null;
      case MISSING:
        return "its output folder " + folder + " doesn't exist.";
      case CANT_CREATE:
        return "you aren't allowed to create content, so it couldn't save its output.";
      default:
        return "you can't save output in " + folder + ".";
    }
  }

  /**
   * The owner a schedule names, or null when it names none; an ambiguous one is refused (the scheduler
   * might read it otherwise), for administrators too.
   */
  static String owner( IJobScheduleRequest schedule ) {
    String owner = null;
    int found = 0;
    List<IJobScheduleParam> params = schedule.getJobParameters();
    if ( params == null ) {
      return null;
    }
    for ( IJobScheduleParam p : params ) {
      String name = p.getName() == null ? "" : p.getName();
      if ( !name.trim().equalsIgnoreCase( ACTION_USER ) ) {
        continue;
      }
      if ( !name.equals( ACTION_USER ) ) {
        throw new IllegalArgumentException( "its owner is named in a way the scheduler might read differently (\"" + name + "\")." );
      }
      if ( ++found > 1 ) {
        throw new IllegalArgumentException( "it names more than one owner." );
      }
      List<String> values = p.getStringValue();
      if ( values == null || values.size() != 1 || values.get( 0 ) == null || values.get( 0 ).isBlank() ) {
        throw new IllegalArgumentException( "it must name exactly one owner." );
      }
      String value = values.get( 0 );
      if ( !value.equals( value.trim() ) ) {
        throw new IllegalArgumentException( "its owner \"" + value + "\" has spaces around the name." );
      }
      owner = value;
    }
    return owner;
  }

  /** CWBA-729: whether an output names a connector table (one that can't be read counts: it can't be imported either). */
  static boolean isConnectorTable( String outputFile ) {
    return outputFile != null
      && outputFile.trim().startsWith( org.pentaho.platform.api.scheduler2.IConnectorRowTarget.SCHEME );
  }
}
