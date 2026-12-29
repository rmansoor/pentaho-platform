/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileDto;
import org.pentaho.platform.web.http.api.resources.services.FileService;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/** CWBA-1021: GET /api/repo/files/search. */
public class FileResourceNameSearchTest {

  private FileResource fileResource;

  @Before
  public void setUp() {
    fileResource = spy( FileResource.class );
    fileResource.fileService = mock( FileService.class );
  }

  @Test
  public void answersTheFilesFoundAndWhetherThereAreMore() throws Exception {
    RepositoryFileDto file = new RepositoryFileDto();
    file.setId( "id-1" );
    file.setName( "Sales.prpt" );
    file.setPath( "/public/Sales.prpt" );
    file.setTitle( "Sales" );
    when( fileResource.fileService.searchFileNames( "sales", 20 ) )
      .thenReturn( new FileService.NameSearchResult<>( List.of( file ), true ) );

    Response response = fileResource.doSearchFileNames( "sales", 20 );

    assertEquals( 200, response.getStatus() );
    JsonNode body = new ObjectMapper().readTree( (String) response.getEntity() );
    assertTrue( body.get( "more" ).asBoolean() );
    assertEquals( 1, body.get( "files" ).size() );
    JsonNode found = body.get( "files" ).get( 0 );
    assertEquals( "/public/Sales.prpt", found.get( "path" ).asText() );
    assertEquals( "Sales.prpt", found.get( "name" ).asText() );
    assertEquals( false, found.get( "folder" ).asBoolean() );
  }

  @Test
  public void saysWhenTheSearchStoppedEarly() throws Exception {
    when( fileResource.fileService.searchFileNames( "sales", null ) )
      .thenReturn( new FileService.NameSearchResult<>( List.of(), false, true ) );
    JsonNode body = new ObjectMapper().readTree( (String) fileResource.doSearchFileNames( "sales", null ).getEntity() );
    assertTrue( body.get( "partial" ).asBoolean() );
    assertTrue( body.get( "more" ).asBoolean() );
  }

  @Test
  public void aCompleteAnswerHasNoPartialFlag() throws Exception {
    when( fileResource.fileService.searchFileNames( "sales", null ) )
      .thenReturn( new FileService.NameSearchResult<>( List.of(), false ) );
    JsonNode body = new ObjectMapper().readTree( (String) fileResource.doSearchFileNames( "sales", null ).getEntity() );
    assertEquals( null, body.get( "partial" ) );
  }

  @Test
  public void refusesAShortTextWith400() {
    when( fileResource.fileService.searchFileNames( "ab", null ) )
      .thenThrow( new IllegalArgumentException( "q needs at least 3 characters" ) );
    Response response = fileResource.doSearchFileNames( "ab", null );
    assertEquals( 400, response.getStatus() );
  }
}
