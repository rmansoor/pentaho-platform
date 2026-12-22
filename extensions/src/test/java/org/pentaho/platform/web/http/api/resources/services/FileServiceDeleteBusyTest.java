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

package org.pentaho.platform.web.http.api.resources.services;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.repository2.unified.webservices.DefaultUnifiedRepositoryWebService;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;

import javax.jcr.InvalidItemStateException;
import javax.jcr.version.VersionException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CWBA-484: a delete that meets a scheduled run writing into the same folder is tried again; still refused, it says
 * so (and the resource answers 409), and nothing else is treated as such a conflict.
 */
public class FileServiceDeleteBusyTest {
  private FileService service;
  private DefaultUnifiedRepositoryWebService ws;
  private IUnifiedRepository repo;
  private int tries;
  private long wait;

  @Before
  public void setUp() {
    tries = FileService.busyTries;
    wait = FileService.busyWaitMs;
    FileService.busyWaitMs = 1;
    service = spy( FileService.class );
    ws = mock( DefaultUnifiedRepositoryWebService.class );
    repo = mock( IUnifiedRepository.class );
    doReturn( ws ).when( service ).getRepoWs();
    doReturn( repo ).when( service ).getRepository();
    when( repo.getFileById( "f1" ) ).thenReturn( mock( RepositoryFile.class ) );
  }

  @After
  public void tearDown() {
    FileService.busyTries = tries;
    FileService.busyWaitMs = wait;
  }

  private static RuntimeException versionConflict() {
    return new DataIntegrityViolationException( "Invalid version graph operation",
      new VersionException( "Version 1.3 does not exist on this version history" ) );
  }

  private static RuntimeException oakConflict() {
    return new ConcurrencyFailureException( "Invalid item state",
      new InvalidItemStateException( "OakState0001: Unresolved conflicts in /home/admin/out" ) );
  }

  @Test
  public void aDeleteThatMeetsAWritingRunIsTriedAgainAndThenWorks() throws Exception {
    int[] calls = { 0 };
    doAnswer( a -> {
      if ( ++calls[ 0 ] < 3 ) {
        throw calls[ 0 ] == 1 ? versionConflict() : oakConflict();
      }
      return null;
    } ).when( ws ).deleteFile( "f1", null );
    service.doDeleteFiles( "f1" );
    assertEquals( 3, calls[ 0 ] );
  }

  @Test
  public void stillRefusedItSaysWhyAndNothingElseIsTried() throws Exception {
    FileService.busyTries = 4;
    RuntimeException conflict = oakConflict();
    doThrow( conflict ).when( ws ).deleteFileWithPermanentFlag( "f1", true, null );
    try {
      service.doDeleteFilesPermanent( "f1,f2" );
      fail( "expected a busy refusal" );
    } catch ( FileService.RepositoryBusyException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "Try again in a moment" ) );
      assertSame( conflict, e.getCause() );
    }
    verify( ws, times( 4 ) ).deleteFileWithPermanentFlag( "f1", true, null );
    verify( ws, times( 0 ) ).deleteFileWithPermanentFlag( "f2", true, null );
  }

  @Test
  public void aFileThatIsGoneAfterAConflictCountsAsDeleted() throws Exception {
    doThrow( versionConflict() ).when( ws ).deleteFile( "f2", null );
    when( repo.getFileById( "f2" ) ).thenReturn( null );
    service.doDeleteFiles( "f2" );
    verify( ws, times( 1 ) ).deleteFile( "f2", null );
  }

  @Test
  public void otherFailuresAreNotTriedAgain() throws Exception {
    IllegalStateException other = new IllegalStateException( "no access" );
    doThrow( other ).when( ws ).deleteFile( nullable( String.class ), nullable( String.class ) );
    try {
      service.doDeleteFiles( "f1" );
      fail( "expected the failure" );
    } catch ( IllegalStateException e ) {
      assertSame( other, e );
    }
    verify( ws, times( 1 ) ).deleteFile( "f1", null );
  }

  @Test
  public void recognisesTheConflictsTheRepositoriesReport() {
    assertTrue( FileService.isWriteConflict( versionConflict() ) );
    assertTrue( FileService.isWriteConflict( oakConflict() ) );
    assertTrue( FileService.isWriteConflict( new RuntimeException( "commit failed",
      new RuntimeException( "OakState0001: Unresolved conflicts" ) ) ) );
    assertFalse( FileService.isWriteConflict( new DataIntegrityViolationException( "duplicate name" ) ) );
    assertFalse( FileService.isWriteConflict( new IllegalStateException( "no access" ) ) );
  }
}
