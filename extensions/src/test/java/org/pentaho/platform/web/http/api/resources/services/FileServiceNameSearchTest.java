/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.api.resources.services;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileTree;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-1021: the capped name search behind the console's Go to. */
public class FileServiceNameSearchTest {

  private final Map<String, List<RepositoryFile>> folders = new HashMap<>();
  private IUnifiedRepository repository;
  private FileService fileService;

  @Before
  public void setUp() {
    repository = mock( IUnifiedRepository.class );
    // The repository as the tree reads one level of it: the folder and its (readable, not hidden) children
    when( repository.getTree( any( RepositoryRequest.class ) ) ).thenAnswer( call -> {
      String path = call.<RepositoryRequest>getArgument( 0 ).getPath();
      List<RepositoryFileTree> children = folders.getOrDefault( path, new ArrayList<>() ).stream()
        .map( f -> new RepositoryFileTree( f, null ) ).collect( Collectors.toList() );
      return new RepositoryFileTree( folder( path ), children );
    } );
    fileService = spy( FileService.class );
    doReturn( repository ).when( fileService ).getRepository();
  }

  private static RepositoryFile folder( String path ) {
    String name = path.substring( path.lastIndexOf( '/' ) + 1 );
    return new RepositoryFile.Builder( path, name ).path( path ).folder( true ).build();
  }

  private static RepositoryFile file( String path ) {
    String name = path.substring( path.lastIndexOf( '/' ) + 1 );
    return new RepositoryFile.Builder( path, name ).path( path ).folder( false ).title( name ).build();
  }

  private void put( String parent, RepositoryFile child ) {
    folders.computeIfAbsent( parent, p -> new ArrayList<>() ).add( child );
  }

  @Test
  public void stopsWalkingOnceTheLimitIsReached() {
    for ( int f = 0; f < 50; f++ ) {
      String dir = "/public/team" + f;
      put( "/public", folder( dir ) );
      for ( int i = 0; i < 200; i++ ) {
        put( dir, file( dir + "/Sales report " + i + ".prpt" ) );
      }
    }
    put( "/", folder( "/public" ) );

    FileService.NameSearchResult<RepositoryFile> found = fileService.findFileNames( "sales", 20 );

    assertEquals( 20, found.getFiles().size() );
    assertTrue( found.isMore() );
    // "/", "/public" and the first team folder: 10,000 matching files, but 3 folders read
    verify( repository, times( 3 ) ).getTree( any( RepositoryRequest.class ) );
  }

  @Test
  public void findsFilesInAnyFolderIgnoringCaseAndAccentsNearestFirst() {
    put( "/", folder( "/public" ) );
    put( "/", folder( "/home" ) );
    put( "/public", file( "/public/Monthly SALES.prpt" ) );
    put( "/public", file( "/public/Other.prpt" ) );
    put( "/public", folder( "/public/deep" ) );
    put( "/public/deep", file( "/public/deep/Résumé sales.xreport" ) );
    put( "/home", file( "/home/sales.ktr" ) );

    FileService.NameSearchResult<RepositoryFile> found = fileService.findFileNames( "SALES", null );

    assertEquals( List.of( "/public/Monthly SALES.prpt", "/home/sales.ktr", "/public/deep/Résumé sales.xreport" ),
      found.getFiles().stream().map( RepositoryFile::getPath ).collect( Collectors.toList() ) );
    assertFalse( found.isMore() );
    assertEquals( 1, fileService.findFileNames( "resume", null ).getFiles().size() );
  }

  @Test
  public void exactlyTheLimitIsNotMore() {
    put( "/", folder( "/public" ) );
    for ( int i = 0; i < 20; i++ ) {
      put( "/public", file( "/public/Sales " + i + ".prpt" ) );
    }
    FileService.NameSearchResult<RepositoryFile> found = fileService.findFileNames( "sales", null );
    assertEquals( 20, found.getFiles().size() );
    assertFalse( found.isMore() );
  }

  @Test
  public void readsEachFolderAsTheTreeDoesWithoutHiddenFilesOrSystemFolders() {
    put( "/", folder( "/public" ) );
    fileService.findFileNames( "sales", null );
    ArgumentCaptor<RepositoryRequest> requests = ArgumentCaptor.forClass( RepositoryRequest.class );
    verify( repository, atLeastOnce() ).getTree( requests.capture() );
    for ( RepositoryRequest request : requests.getAllValues() ) {
      assertFalse( request.isShowHidden() );
      assertFalse( request.isIncludeSystemFolders() );
      assertEquals( Integer.valueOf( 1 ), request.getDepth() );
    }
  }

  @Test
  public void refusesShortTextAndLimitsOutOfRange() {
    expectRefused( "ab", null );
    expectRefused( " a b ", null );
    expectRefused( null, null );
    expectRefused( "sales", 0 );
    expectRefused( "sales", 51 );
    fileService.findFileNames( "sales", 50 );
  }

  private void expectRefused( String query, Integer limit ) {
    try {
      fileService.findFileNames( query, limit );
      fail( "expected a refusal for " + query + " / " + limit );
    } catch ( IllegalArgumentException expected ) {
      // refused
    }
  }
}
