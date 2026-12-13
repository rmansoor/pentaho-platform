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

import org.junit.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.repository2.unified.fileio.RepositoryFileOutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import static org.junit.Assert.*;

public class RepositoryFileStreamProviderTest {

  RepositoryFileStreamProvider repositoryFileStreamProvider;
  RepositoryFileOutputStream outputStream;
  String appendDateFormat;
  DateTimeFormatter formatter;

  @Test
  public void testWriteFile() throws Exception {
    LocalDateTime now = LocalDateTime.now();

    appendDateFormat = "yyyyMMddHHmmss";
    repositoryFileStreamProvider = new RepositoryFileStreamProvider( "/home/admin/one.xanalyzer", "/home/admin/one.*", false, appendDateFormat );
    outputStream = (RepositoryFileOutputStream) repositoryFileStreamProvider.getOutputStream();
    formatter = DateTimeFormatter.ofPattern( appendDateFormat );
    assertEquals( true, outputStream.getFilePath().startsWith( "/home/admin/one" ) );
    assertEquals( 29, outputStream.getFilePath().length() );

    appendDateFormat = "yyyy-MM-dd";
    repositoryFileStreamProvider.setAppendDateFormat( appendDateFormat );
    formatter = DateTimeFormatter.ofPattern( appendDateFormat );
    outputStream = (RepositoryFileOutputStream) repositoryFileStreamProvider.getOutputStream();
    assertEquals( "/home/admin/one" + now.format( formatter ), outputStream.getFilePath() );

    appendDateFormat = "yyyyMMdd";
    repositoryFileStreamProvider.setAppendDateFormat( appendDateFormat );
    formatter = DateTimeFormatter.ofPattern( appendDateFormat );
    outputStream = (RepositoryFileOutputStream) repositoryFileStreamProvider.getOutputStream();
    assertEquals( "/home/admin/one" + now.format( formatter ), outputStream.getFilePath() );

    appendDateFormat = "MM-dd-yyyy";
    repositoryFileStreamProvider.setAppendDateFormat( appendDateFormat );
    formatter = DateTimeFormatter.ofPattern( appendDateFormat );
    outputStream = (RepositoryFileOutputStream) repositoryFileStreamProvider.getOutputStream();
    assertEquals( "/home/admin/one" + now.format( formatter ), outputStream.getFilePath() );

    appendDateFormat = "MM-dd-yy";
    repositoryFileStreamProvider.setAppendDateFormat( "MM-dd-yy" );
    formatter = DateTimeFormatter.ofPattern( appendDateFormat );
    outputStream = (RepositoryFileOutputStream) repositoryFileStreamProvider.getOutputStream();
    assertEquals( "/home/admin/one" + now.format( formatter ), outputStream.getFilePath() );

    appendDateFormat = "dd-MM-yyyy";
    repositoryFileStreamProvider.setAppendDateFormat( "dd-MM-yyyy" );
    formatter = DateTimeFormatter.ofPattern( appendDateFormat );
    outputStream = (RepositoryFileOutputStream) repositoryFileStreamProvider.getOutputStream();
    assertEquals( "/home/admin/one" + now.format( formatter ), outputStream.getFilePath() );
  }

  // CWBA-374: a run writes as the schedule's owner, who must be able to write to the output folder

  private static IUnifiedRepository repositoryWith( boolean folderExists, boolean writable ) {
    IUnifiedRepository repo = Mockito.mock( IUnifiedRepository.class );
    if ( folderExists ) {
      Mockito.when( repo.getFile( "/public/Team Reports" ) ).thenReturn( new RepositoryFile.Builder( "Team Reports" ).folder( true ).build() );
    }
    Mockito.when( repo.hasAccess( Mockito.eq( "/public/Team Reports" ), Mockito.eq( java.util.EnumSet.of( RepositoryFilePermission.WRITE ) ) ) ).thenReturn( writable );
    return repo;
  }

  @Test
  public void aRunMayWriteWhereItsOwnerMay() throws Exception {
    IUnifiedRepository repo = repositoryWith( true, true );
    try ( MockedStatic<PentahoSystem> system = Mockito.mockStatic( PentahoSystem.class ) ) {
      system.when( () -> PentahoSystem.get( IUnifiedRepository.class ) ).thenReturn( repo );
      new RepositoryFileStreamProvider( "/public/a.prpt", "/public/Team Reports/Sales.*", true ).checkCanWrite( "/public/Team Reports/Sales.pdf" );
    }
  }

  @Test
  public void aRunRefusesAFolderItsOwnerCantWriteToSayingSo() {
    IUnifiedRepository readOnly = repositoryWith( true, false );
    IUnifiedRepository missing = repositoryWith( false, true );
    try ( MockedStatic<PentahoSystem> system = Mockito.mockStatic( PentahoSystem.class ) ) {
      system.when( () -> PentahoSystem.get( IUnifiedRepository.class ) ).thenReturn( readOnly );
      Exception e = assertThrows( java.io.IOException.class, () -> new RepositoryFileStreamProvider( "/public/a.prpt", "/public/Team Reports/Sales.*", true )
        .checkCanWrite( "/public/Team Reports/Sales.pdf" ) );
      assertTrue( e.getMessage(), e.getMessage().contains( "the schedule's owner doesn't have permission to write there" ) );
      system.when( () -> PentahoSystem.get( IUnifiedRepository.class ) ).thenReturn( missing );
      e = assertThrows( java.io.IOException.class, () -> new RepositoryFileStreamProvider( "/public/a.prpt", "/public/Team Reports/Sales.*", true )
        .checkCanWrite( "/public/Team Reports/Sales.pdf" ) );
      assertTrue( e.getMessage(), e.getMessage().contains( "the folder doesn't exist" ) );
    }
  }
}
