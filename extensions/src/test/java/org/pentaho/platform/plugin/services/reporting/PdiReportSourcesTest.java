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

package org.pentaho.platform.plugin.services.reporting;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PdiReportSourcesTest {
  private static final String SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
  private static final String OTHER = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";
  private static final RepositoryFileSid ADMIN = new RepositoryFileSid( "admin", RepositoryFileSid.Type.USER );
  private static final RepositoryFileSid ADMINISTRATORS =
    new RepositoryFileSid( "Administrator", RepositoryFileSid.Type.ROLE );
  private static final RepositoryFileSid SUZY = new RepositoryFileSid( "suzy", RepositoryFileSid.Type.USER );
  private static final RepositoryFileSid AUTHENTICATED =
    new RepositoryFileSid( "Authenticated", RepositoryFileSid.Type.ROLE );

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  private Supplier<Path> allowListFile;
  private PdiReportSources.Writers writers;
  private Supplier<Boolean> caller;
  private PdiReportSources.Administrators administrators;
  private List<RepositoryFileSid> fileWriters;
  private boolean callerIsAdmin;

  @Before
  public void setUp() throws Exception {
    allowListFile = PdiReportSources.allowListFile;
    writers = PdiReportSources.writers;
    caller = PdiReportSources.callerIsAdministrator;
    administrators = PdiReportSources.administrators;
    Path list = folder.newFile( "allowed.txt" ).toPath();
    PdiReportSources.allowListFile = () -> list;
    PdiReportSources.writers = path -> "/public/sales.prpt".equals( path ) ? fileWriters : null;
    PdiReportSources.callerIsAdministrator = () -> callerIsAdmin;
    PdiReportSources.administrators = sid -> sid.equals( ADMIN ) || sid.equals( ADMINISTRATORS );
  }

  @After
  public void tearDown() {
    PdiReportSources.allowListFile = allowListFile;
    PdiReportSources.writers = writers;
    PdiReportSources.callerIsAdministrator = caller;
    PdiReportSources.administrators = administrators;
  }

  @Test
  public void aReportOnlyAdministratorsCanChangeRuns() {
    fileWriters = Arrays.asList( ADMIN, ADMINISTRATORS );
    assertNull( PdiReportSources.refusal( "pentaho2", "/public/sales.prpt", "t", SHA ) );
  }

  @Test
  public void aReportSomeoneElseCanChangeIsRefusedAndNamesThem() {
    fileWriters = Arrays.asList( ADMIN, SUZY, AUTHENTICATED );
    String why = PdiReportSources.refusal( "pentaho2", "/public/sales.prpt", "t", SHA );
    assertNotNull( why );
    assertTrue( why, why.contains( "user suzy" ) && why.contains( "role Authenticated" ) );
    assertTrue( why, !why.contains( "user admin" ) && !why.contains( "role Administrator" ) );
    // tells an administrator both ways out, with the hash to allow
    assertTrue( why, why.contains( "remove write permission" ) );
    assertTrue( why, why.contains( SHA ) && why.contains( PdiReportSources.ALLOW_LIST ) );
  }

  @Test
  public void aReportPublishedBySomeoneElseIsRefusedEvenForAnAdministratorRunningIt() {
    fileWriters = Collections.singletonList( SUZY );
    callerIsAdmin = true;
    assertNotNull( PdiReportSources.refusal( "pentaho2", "/public/sales.prpt", "t", SHA ) );
  }

  @Test
  public void aMissingRepositoryFileIsRefused() {
    callerIsAdmin = true;
    assertNotNull( PdiReportSources.refusal( "pentaho2", "/public/gone.prpt", "t", SHA ) );
  }

  @Test
  public void aReportFromElsewhereRunsOnlyForAnAdministrator() {
    assertNotNull( PdiReportSources.refusal( "raw", "bytes", "t", SHA ) );
    assertNotNull( PdiReportSources.refusal( null, null, "t", SHA ) );
    callerIsAdmin = true;
    assertNull( PdiReportSources.refusal( "raw", "bytes", "t", SHA ) );
  }

  @Test
  public void theAllowListLetsATransformationRunWhoeverCanChangeTheReport() throws Exception {
    fileWriters = Collections.singletonList( SUZY );
    write( "# comment\n  " + SHA.toUpperCase() + "   # Sales cleanup\nnot-a-hash\n" );
    assertNull( PdiReportSources.refusal( "pentaho2", "/public/sales.prpt", "t", SHA ) );
    assertNull( PdiReportSources.refusal( "raw", "bytes", "t", SHA ) );
    assertNotNull( PdiReportSources.refusal( "pentaho2", "/public/sales.prpt", "t", OTHER ) );
    assertEquals( 1, PdiReportSources.allowList().size() );
  }

  @Test
  public void theAllowListIsEmptyByDefaultAndReadAgainWhenItChanges() throws Exception {
    assertTrue( PdiReportSources.allowList().isEmpty() );
    write( SHA + "\n" );
    assertEquals( Collections.singleton( SHA ), PdiReportSources.allowList() );
    write( OTHER + "\n" );
    Set<String> now = PdiReportSources.allowList();
    assertEquals( Collections.singleton( OTHER ), now );
  }

  @Test
  public void aFailingCheckRefuses() {
    PdiReportSources.writers = path -> {
      throw new IllegalStateException( "repository down" );
    };
    assertNotNull( PdiReportSources.refusal( "pentaho2", "/public/sales.prpt", "t", SHA ) );
  }

  private void write( String text ) throws Exception {
    Path file = PdiReportSources.allowListFile.get();
    FileTime before = Files.getLastModifiedTime( file );
    Files.write( file, text.getBytes( StandardCharsets.UTF_8 ) );
    // the list is cached by modification time: make sure each write is seen as a change
    Files.setLastModifiedTime( file, FileTime.fromMillis( before.toMillis() + 2000 ) );
  }
}
