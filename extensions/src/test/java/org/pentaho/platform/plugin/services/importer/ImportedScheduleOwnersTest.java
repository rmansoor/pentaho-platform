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
import org.junit.Test;
import org.pentaho.platform.api.scheduler2.IJobScheduleParam;
import org.pentaho.platform.api.scheduler2.IJobScheduleRequest;
import org.pentaho.platform.web.http.filters.ScheduleOutputFolderFilter;
import org.pentaho.platform.web.http.filters.ScheduleOutputFolderFilter.Folder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-378: which of a manifest's schedules an importer may create, and as whom. */
public class ImportedScheduleOwnersTest {

  private final Map<String, Folder> folders = new HashMap<>();
  private final Log importLog = mock( Log.class );

  private ImportedScheduleOwners as( String me, boolean admin ) {
    return new ImportedScheduleOwners( new ScheduleOutputFolderFilter.Platform() {
      @Override
      public Folder folder( String path, String user ) {
        return folders.getOrDefault( path, Folder.WRITABLE );
      }

      @Override
      public String currentUser() {
        return me;
      }

      @Override
      public boolean isAdministrator() {
        return admin;
      }

      @Override
      public boolean userExists( String user ) {
        return true;
      }
    } );
  }

  private static IJobScheduleParam param( String name, String... values ) {
    IJobScheduleParam p = mock( IJobScheduleParam.class );
    when( p.getName() ).thenReturn( name );
    when( p.getStringValue() ).thenReturn( new ArrayList<>( Arrays.asList( values ) ) );
    return p;
  }

  private static IJobScheduleRequest schedule( String name, String output, IJobScheduleParam... params ) {
    IJobScheduleRequest r = mock( IJobScheduleRequest.class );
    when( r.getJobName() ).thenReturn( name );
    when( r.getOutputFile() ).thenReturn( output );
    when( r.getJobParameters() ).thenReturn( new ArrayList<>( Arrays.asList( params ) ) );
    return r;
  }

  private static IJobScheduleRequest runAs( String name, String owner ) {
    return schedule( name, "/public/Reports/" + name + ".*", param( ImportedScheduleOwners.ACTION_USER, owner ), param( "TopCount", "3" ) );
  }

  private static List<String> names( List<IJobScheduleRequest> schedules ) {
    List<String> out = new ArrayList<>();
    schedules.forEach( s -> out.add( s.getJobName() ) );
    return out;
  }

  @Test
  public void someoneWhoIsntAnAdministratorCantImportAScheduleThatRunsAsSomeoneElse() {
    List<IJobScheduleRequest> schedules = new ArrayList<>( List.of(
      runAs( "Admin's", "admin" ), runAs( "Mine", "suzy" ), schedule( "Nobody named", "/public/Reports" ) ) );

    List<String> refused = as( "suzy", false ).vet( schedules, importLog );

    assertEquals( "no job is left that would run as admin", List.of( "Mine", "Nobody named" ), names( schedules ) );
    assertEquals( List.of( "The schedule \"Admin's\" wasn't imported: it runs as admin, and only an administrator can import "
      + "a schedule that runs as someone else." ), refused );
    verify( importLog ).warn( refused.get( 0 ) );
  }

  @Test
  public void anAdministratorsRestoreKeepsEveryOwner() {
    folders.put( "/public/Reports", Folder.READ_ONLY ); // as found mid-restore: not the restore's business here
    List<IJobScheduleRequest> schedules = new ArrayList<>( List.of(
      runAs( "Admin's", "admin" ), runAs( "Suzy's", "suzy" ), runAs( "Tiffany's", "tiffany" ) ) );

    List<String> refused = as( "admin", true ).vet( schedules, importLog );

    assertTrue( refused.isEmpty() );
    assertEquals( List.of( "Admin's", "Suzy's", "Tiffany's" ), names( schedules ) );
    verify( importLog, never() ).warn( anyString() );
  }

  @Test
  public void anOwnerInAnotherCaseOrWithSpacesIsntTheImporter() {
    List<IJobScheduleRequest> schedules = new ArrayList<>( List.of(
      runAs( "Cased", "Suzy" ), runAs( "Spaced", " suzy " ), runAs( "Admin cased", "ADMIN" ) ) );

    List<String> refused = as( "suzy", false ).vet( schedules, importLog );

    assertTrue( schedules.isEmpty() );
    assertEquals( "The schedule \"Cased\" wasn't imported: it runs as Suzy, and only an administrator can import a schedule "
      + "that runs as someone else.", refused.get( 0 ) );
    assertEquals( "The schedule \"Spaced\" wasn't imported: its owner \" suzy \" has spaces around the name.", refused.get( 1 ) );
    assertTrue( refused.get( 2 ), refused.get( 2 ).contains( "it runs as ADMIN" ) );
  }

  @Test
  public void anOwnerTheSchedulerMightReadAnotherWayIsRefusedForAdministratorsToo() {
    for ( IJobScheduleRequest ambiguous : List.of(
      schedule( "Two entries", null, param( ImportedScheduleOwners.ACTION_USER, "admin" ),
        param( ImportedScheduleOwners.ACTION_USER, "suzy" ) ),
      schedule( "Two values", null, param( ImportedScheduleOwners.ACTION_USER, "suzy", "admin" ) ),
      schedule( "No value", null, param( ImportedScheduleOwners.ACTION_USER ) ),
      schedule( "Name cased", null, param( "actionadapterquartzjob-actionuser", "admin" ) ) ) ) {
      for ( boolean admin : new boolean[] { false, true } ) {
        List<IJobScheduleRequest> schedules = new ArrayList<>( List.of( ambiguous ) );
        List<String> refused = as( admin ? "admin" : "suzy", admin ).vet( schedules, importLog );
        assertTrue( ambiguous.getJobName() + " as " + ( admin ? "admin" : "suzy" ), schedules.isEmpty() );
        assertEquals( 1, refused.size() );
      }
    }
  }

  @Test
  public void theImportersOwnScheduleMustBeAbleToSaveItsOutput() {
    folders.put( "/public/Reports", Folder.READ_ONLY );
    folders.put( "/home/suzy/Gone", Folder.MISSING );
    folders.put( "/home/suzy", Folder.CANT_CREATE );
    List<IJobScheduleRequest> schedules = new ArrayList<>( List.of(
      runAs( "Read only", "suzy" ),
      schedule( "Gone", "/home/suzy/Gone/Gone.*", param( ImportedScheduleOwners.ACTION_USER, "suzy" ) ),
      schedule( "No create", "/home/suzy/", param( ImportedScheduleOwners.ACTION_USER, "suzy" ) ) ) );

    List<String> refused = as( "suzy", false ).vet( schedules, importLog );

    assertTrue( schedules.isEmpty() );
    assertEquals( List.of(
      "The schedule \"Read only\" wasn't imported: you can't save output in /public/Reports.",
      "The schedule \"Gone\" wasn't imported: its output folder /home/suzy/Gone doesn't exist.",
      "The schedule \"No create\" wasn't imported: you aren't allowed to create content, so it couldn't save its output." ),
      refused );
  }

  @Test
  public void aCloudTargetIsLeftOutForEveryoneAndAnUnknownOwnerIsSaidForAnAdministrator() {
    List<IJobScheduleRequest> schedules = new ArrayList<>( List.of(
      schedule( "To S3", "cloud:c1/reports", param( ImportedScheduleOwners.ACTION_USER, "admin" ) ),
      runAs( "Directory user", "nobody" ) ) );
    ImportedScheduleOwners admin = new ImportedScheduleOwners( new ScheduleOutputFolderFilter.Platform() {
      public Folder folder( String path, String user ) {
        return Folder.WRITABLE;
      }

      public String currentUser() {
        return "admin";
      }

      public boolean isAdministrator() {
        return true;
      }

      public boolean userExists( String user ) {
        return !"nobody".equals( user );
      }
    } );

    List<String> refused = admin.vet( schedules, importLog );

    assertEquals( List.of( "The schedule \"To S3\" wasn't imported: its output goes to a cloud connection, which an import "
      + "can't set up yet; schedule it again in the console." ), refused );
    assertEquals( List.of( "Directory user" ), names( schedules ) );
    verify( importLog ).warn( "The schedule \"Directory user\" runs as nobody, who isn't a known user yet; it won't run until they are." );
  }

  @Test
  public void aLineBreakInANameCantFakeAnImportLogLine() {
    List<IJobScheduleRequest> schedules = new ArrayList<>( List.of( runAs( "X\nThe schedule \"Y\" was fine", "admin" ) ) );
    List<String> refused = as( "suzy", false ).vet( schedules, importLog );
    assertTrue( refused.get( 0 ), refused.get( 0 ).startsWith( "The schedule \"X?The schedule" ) );
  }

  @Test
  public void nothingToVet() {
    assertTrue( as( "suzy", false ).vet( null, importLog ).isEmpty() );
    assertTrue( as( "suzy", false ).vet( new ArrayList<>(), importLog ).isEmpty() );
  }
}
