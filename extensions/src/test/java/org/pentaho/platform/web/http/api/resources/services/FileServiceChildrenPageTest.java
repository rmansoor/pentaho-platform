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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileDto;
import org.pentaho.platform.repository2.unified.webservices.DefaultUnifiedRepositoryWebService;
import org.pentaho.platform.repository2.unified.webservices.RepositoryFileAdapter;

/**
 * Paged folder listings must return the same children, in the same order, as the unpaged listing.
 */
public class FileServiceChildrenPageTest {

  private static final String FOLDER_PATH = "/home/suzy";
  private static final String FOLDER_ID = ":home:suzy";

  // Titles whose collator order differs from String order: case, accents, a tie broken lexically
  private static final List<String> TITLES = Arrays.asList( "beta", "Alpha", "alpha", "Ärger", "delta", "Charlie" );

  private FileService fileService;
  private IUnifiedRepository repository;
  private DefaultUnifiedRepositoryWebService repoWs;
  private List<RepositoryFile> children;

  @Before
  public void setUp() {
    fileService = spy( new FileService() );
    repository = mock( IUnifiedRepository.class );
    repoWs = mock( DefaultUnifiedRepositoryWebService.class );
    doReturn( repository ).when( fileService ).getRepository();
    doReturn( repoWs ).when( fileService ).getRepoWs();
    doReturn( Collator.getInstance( Locale.ENGLISH ) ).when( fileService ).getCollatorInstance();

    RepositoryFileDto folder = new RepositoryFileDto();
    folder.setId( "folder-id" );
    folder.setPath( FOLDER_PATH );
    when( repoWs.getFile( FOLDER_PATH ) ).thenReturn( folder );

    children = new ArrayList<>();
    for ( int i = 0; i < TITLES.size(); i++ ) {
      children.add( new RepositoryFile.Builder( "id-" + i, "file-" + i + ".prpt" ).title( TITLES.get( i ) )
        .path( FOLDER_PATH + "/file-" + i + ".prpt" ).build() );
    }
    when( repository.getChildren( any( RepositoryRequest.class ) ) ).thenReturn( children );
  }

  @Test
  public void pagesConcatenateToTheUnpagedOrder() {
    List<String> paged = new ArrayList<>();
    for ( int offset = 0; offset < TITLES.size(); offset += 4 ) {
      for ( RepositoryFileDto dto : fileService.doGetChildren( FOLDER_ID, null, false, false, offset, 4 ) ) {
        paged.add( dto.getTitle() );
      }
    }
    assertEquals( titlesInUnpagedOrder(), paged );
  }

  @Test
  public void onlyThePageIsConverted() {
    List<RepositoryFileDto> page = fileService.doGetChildren( FOLDER_ID, null, false, false, 2, 3 );
    assertEquals( 3, page.size() );
    assertEquals( titlesInUnpagedOrder().subList( 2, 5 ), titles( page ) );
    // the unpaged path converts every child; the paged one must not go through it
    verify( repoWs, never() ).getChildrenFromRequest( any( RepositoryRequest.class ) );
  }

  @Test
  public void lastPageIsShortAndPastTheEndIsEmpty() {
    assertEquals( 2, fileService.doGetChildren( FOLDER_ID, null, false, false, 4, 10 ).size() );
    assertTrue( fileService.doGetChildren( FOLDER_ID, null, false, false, 50, 10 ).isEmpty() );
  }

  @Test
  public void offsetWithoutLimitReturnsTheRest() {
    assertEquals( titlesInUnpagedOrder().subList( 1, TITLES.size() ),
      titles( fileService.doGetChildren( FOLDER_ID, null, false, false, 1, null ) ) );
  }

  @Test
  public void hugeLimitDoesNotOverflow() {
    assertEquals( TITLES.size() - 1,
      fileService.doGetChildren( FOLDER_ID, null, false, false, 1, Integer.MAX_VALUE ).size() );
  }

  @Test
  public void noOffsetOrLimitUsesTheUnpagedPath() {
    when( repoWs.getChildrenFromRequest( any( RepositoryRequest.class ) ) ).thenReturn( new ArrayList<>() );
    fileService.doGetChildren( FOLDER_ID, null, false, false, null, null );
    verify( repoWs ).getChildrenFromRequest( any( RepositoryRequest.class ) );
    verify( repository, never() ).getChildren( any( RepositoryRequest.class ) );
  }

  @Test( expected = IllegalArgumentException.class )
  public void negativeOffsetIsRejected() {
    fileService.doGetChildren( FOLDER_ID, null, false, false, -1, 10 );
  }

  @Test( expected = IllegalArgumentException.class )
  public void zeroLimitIsRejected() {
    fileService.doGetChildren( FOLDER_ID, null, false, false, 0, 0 );
  }

  /**
   * CWBA-171: with foldersFirst, a folder whose title sorts last ("Zeta") is on the first page, and the pages still
   * concatenate to the unpaged foldersFirst order: folders by title, then files by title.
   */
  @Test
  public void foldersFirstPagesPutEveryFolderBeforeEveryFile() {
    List<String> filesInTitleOrder = titlesInUnpagedOrder();
    children.add( folder( "Zeta" ) );
    children.add( folder( "archive" ) );
    children.add( folder( "Mid" ) );
    when( repoWs.getChildrenFromRequest( any( RepositoryRequest.class ) ) ).thenAnswer( inv -> dtos( children ) );

    List<String> paged = new ArrayList<>();
    for ( int offset = 0; offset < children.size(); offset += 4 ) {
      paged.addAll( titles( fileService.doGetChildren( FOLDER_ID, null, false, false, offset, 4, true ) ) );
    }
    List<String> expected = new ArrayList<>( Arrays.asList( "archive", "Mid", "Zeta" ) );
    expected.addAll( filesInTitleOrder );
    assertEquals( expected, paged );
    assertEquals( expected, titles( fileService.doGetChildren( FOLDER_ID, null, false, false, true ) ) );
    assertEquals( expected, titles( fileService.doGetChildren( FOLDER_ID, null, false, false, null, null, true ) ) );
  }

  @Test
  public void withoutFoldersFirstFoldersStayInTitleOrder() {
    children.add( folder( "Zeta" ) );
    List<String> paged = new ArrayList<>();
    for ( int offset = 0; offset < children.size(); offset += 4 ) {
      paged.addAll( titles( fileService.doGetChildren( FOLDER_ID, null, false, false, offset, 4 ) ) );
    }
    assertEquals( "Zeta", paged.get( paged.size() - 1 ) );
  }

  /** CWBA-172: a search ignores case and accents and needs every word, in the title or the file name. */
  @Test
  public void searchMatchesEveryWordIgnoringCaseAndAccents() {
    // titles: beta, Alpha, alpha, Ärger, delta, Charlie; names file-0.prpt .. file-5.prpt
    assertEquals( Arrays.asList( "Ärger" ), titles( search( "arger", null, null ) ) );
    assertEquals( Arrays.asList( "Alpha", "alpha" ), titles( search( "ALPHA", null, null ) ) );
    assertEquals( Arrays.asList( "delta" ), titles( search( "  Delta   file-4  ", null, null ) ) );
    assertTrue( search( "delta file-0", null, null ).isEmpty() );
    assertEquals( TITLES.size(), search( "prpt", null, null ).size() ); // the file name counts
  }

  @Test
  public void searchPagesAndPutsFoldersFirst() {
    children.add( folder( "Zeta alpha" ) );
    List<String> paged = new ArrayList<>();
    for ( int offset = 0; offset < 10; offset += 2 ) {
      paged.addAll( titles( fileService.doGetChildren( FOLDER_ID, null, false, false, offset, 2, true, "alpha" ) ) );
    }
    assertEquals( Arrays.asList( "Zeta alpha", "Alpha", "alpha" ), paged );
  }

  /** Without offset and limit a search still matches before converting, instead of converting every child. */
  @Test
  public void searchConvertsOnlyTheMatches() {
    assertEquals( 2, search( "alpha", null, null ).size() );
    verify( repoWs, never() ).getChildrenFromRequest( any( RepositoryRequest.class ) );
  }

  @Test
  public void blankSearchIsTheUsualListing() {
    when( repoWs.getChildrenFromRequest( any( RepositoryRequest.class ) ) ).thenAnswer( inv -> dtos( children ) );
    assertEquals( TITLES.size(), search( "   ", null, null ).size() );
    verify( repoWs ).getChildrenFromRequest( any( RepositoryRequest.class ) );
  }

  @Test
  public void foldAndWords() {
    assertEquals( "resume", FileService.fold( "Résumé" ) );
    assertEquals( Arrays.asList( "q3", "review" ), FileService.searchWords( " Q3\tREVIEW " ) );
    assertTrue( FileService.searchWords( null ).isEmpty() );
  }

  private List<RepositoryFileDto> search( String q, Integer offset, Integer limit ) {
    return fileService.doGetChildren( FOLDER_ID, null, false, false, offset, limit, false, q );
  }

  private static RepositoryFile folder( String title ) {
    return new RepositoryFile.Builder( "id-" + title, title ).title( title ).folder( true )
      .path( FOLDER_PATH + "/" + title ).build();
  }

  private static List<RepositoryFileDto> dtos( List<RepositoryFile> files ) {
    List<RepositoryFileDto> all = new ArrayList<>();
    RepositoryFileAdapter adapter = new RepositoryFileAdapter();
    for ( RepositoryFile file : files ) {
      all.add( adapter.marshal( file ) );
    }
    return all;
  }

  /** What the unpaged call returns: every child converted, then sorted by locale title. */
  private List<String> titlesInUnpagedOrder() {
    List<RepositoryFileDto> all = new ArrayList<>();
    RepositoryFileAdapter adapter = new RepositoryFileAdapter();
    for ( RepositoryFile child : children ) {
      all.add( adapter.marshal( child ) );
    }
    fileService.sortByLocaleTitle( fileService.getCollator( Collator.PRIMARY ), all );
    return titles( all );
  }

  private static List<String> titles( List<RepositoryFileDto> dtos ) {
    List<String> titles = new ArrayList<>();
    for ( RepositoryFileDto dto : dtos ) {
      titles.add( dto.getTitle() );
    }
    return titles;
  }
}
