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
package org.pentaho.platform.tray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileTree;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;

public class PipelineReadersScanTest {

  static final String KETTLE_CDA = "<CDADescriptor><DataSources><Connection id=\"1\" type=\"kettle.TransFromFile\">"
    + "<KtrFile>orders.ktr</KtrFile></Connection></DataSources></CDADescriptor>";
  static final String SQL_CDA = "<CDADescriptor><DataSources><Connection id=\"1\" type=\"sql.jndi\"><Jndi>x</Jndi></Connection>"
    + "</DataSources></CDADescriptor>";

  /** A repository as one person sees it: only the files given. */
  static IUnifiedRepository repo( String... pathsAndContents ) {
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    List<RepositoryFileTree> children = new ArrayList<>();
    for ( int i = 0; i < pathsAndContents.length; i += 2 ) {
      String path = pathsAndContents[ i ];
      byte[] content = pathsAndContents[ i + 1 ].getBytes( StandardCharsets.UTF_8 );
      RepositoryFile f = new RepositoryFile.Builder( path.substring( path.lastIndexOf( '/' ) + 1 ) ).id( path ).path( path )
        .fileSize( content.length ).build();
      children.add( new RepositoryFileTree( f, null ) );
      when( repo.getFile( path ) ).thenReturn( f );
      when( repo.getDataForRead( path, SimpleRepositoryFileData.class ) )
        .thenAnswer( a -> new SimpleRepositoryFileData( new ByteArrayInputStream( content ), "UTF-8", "text/xml" ) );
    }
    RepositoryFile root = new RepositoryFile.Builder( "" ).id( "/" ).path( "/" ).folder( true ).build();
    when( repo.getTree( anyString(), anyInt(), any(), anyBoolean() ) ).thenReturn( new RepositoryFileTree( root, children ) );
    return repo;
  }

  @Test
  public void listsWhatThePersonMayReadAndOnlyCountsTheRest() {
    IUnifiedRepository mine = repo( "/public/d/sales.cda", KETTLE_CDA, "/public/d/sales.wcdf", "<cdf/>", "/public/d/other.cda", SQL_CDA,
      "/public/etl/orders.ktr", "<transformation/>" );
    PipelineReadersScan.Result r = PipelineReadersScan.scan( mine, 7 );
    assertEquals( 2, r.looked() );
    assertEquals( 5, r.notYours() );
    assertEquals( List.of( "/public/d/sales.cda", "/public/d/sales.wcdf" ), r.entries().stream().map( PipelineReadersScan.Entry::path ).toList() );
    assertEquals( "dashboard", r.entries().get( 1 ).kind() );
    assertEquals( Boolean.FALSE, r.entries().get( 0 ).uses().get( 0 ).exists() );
    assertFalse( r.cut() );
  }

  @Test
  public void aReportReadingThroughACdaFileWithoutATransformationIsNotListed() throws Exception {
    java.io.ByteArrayOutputStream zip = new java.io.ByteArrayOutputStream();
    try ( java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream( zip ) ) {
      z.putNextEntry( new java.util.zip.ZipEntry( "datasources/cda-ds.xml" ) );
      z.write( "<data:cda-datasource xmlns:data=\"x\"><data:config path=\"/public/d/other.cda\"/></data:cda-datasource>".getBytes() );
    }
    IUnifiedRepository mine = repo( "/public/d/other.cda", SQL_CDA, "/public/r.prpt", zip.toString( StandardCharsets.ISO_8859_1 ) );
    PipelineReadersScan.Result r = PipelineReadersScan.scan( mine, -1 );
    assertTrue( r.entries().toString(), r.entries().isEmpty() );
    assertEquals( -1, r.notYours() );
  }

  @Test
  public void aDamagedFileIsNamedAsUnreadable() {
    PipelineReadersScan.Result r = PipelineReadersScan.scan( repo( "/public/broken.cda", "<CDADescriptor>" ), 1 );
    assertEquals( List.of( "/public/broken.cda" ), r.unreadable() );
    assertEquals( List.of(), r.tooLarge() );
  }
}
