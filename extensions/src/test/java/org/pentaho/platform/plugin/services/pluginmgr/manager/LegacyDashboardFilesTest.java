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

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class LegacyDashboardFilesTest {

  /** A repository in memory: folders and files with content. */
  static class Repo implements LegacyDashboardFiles.Source {
    final Map<String, List<RepositoryFile>> children = new HashMap<>();
    final Map<String, String> content = new HashMap<>();
    final List<String> read = new ArrayList<>();

    Repo add( String path, String text ) {
      String parent = path.substring( 0, path.lastIndexOf( '/' ) );
      String name = path.substring( path.lastIndexOf( '/' ) + 1 );
      boolean folder = text == null;
      children.computeIfAbsent( parent, k -> new ArrayList<>() ).add(
        new RepositoryFile.Builder( path, name ).path( path ).folder( folder ).lastModificationDate( new Date( 0 ) )
          .build() );
      if ( !folder ) {
        content.put( path, text );
      }
      return this;
    }

    @Override
    public List<RepositoryFile> children( String folderPath ) {
      return children.getOrDefault( folderPath, List.of() );
    }

    @Override
    public String text( RepositoryFile file, int maxBytes ) {
      read.add( file.getPath() );
      return content.get( file.getPath() );
    }

    @Override
    public String owner( RepositoryFile file ) {
      return file.getPath().startsWith( "/home/suzy" ) ? "suzy" : "admin";
    }
  }

  static List<String> paths( LegacyDashboardFiles.Result r ) {
    return r.files().stream().map( f -> f.kind() + " " + f.path() + " " + f.owner() ).collect( Collectors.toList() );
  }

  @Test
  public void listsDashboardsQueriesAndTheActionSequencesTheyUse() {
    Repo repo = new Repo()
      .add( "/public/Sales", null )
      .add( "/public/Sales/board.wcdf", "x" )
      .add( "/public/Sales/board.cdfde", "x" )
      .add( "/public/Sales/q.cda", "x" )
      .add( "/public/Sales/top10.xaction", "<action-sequence/>" )
      .add( "/public/Reports", null )
      .add( "/public/Reports/report.prpt", "x" )
      .add( "/public/Reports/plain.xaction", "<action-sequence>SQLLookupRule</action-sequence>" )
      .add( "/public/Reports/chart.xaction", "require(['cdf/dashboard/Utf8Encoder'])" )
      .add( "/home/suzy", null )
      .add( "/home/suzy/Mine.XCDF", "x" )
      .add( "/etc/x.cda", "x" );
    // depth first in name order: /public/Reports before /public/Sales, then /home; /etc is the server's own
    LegacyDashboardFiles.Result r = LegacyDashboardFiles.find( repo, List.of( "pentaho-cdf", "cda" ) );
    assertFalse( "not all four packages", r.installed() );
    assertFalse( r.truncated() );
    assertEquals( List.of(
      "xaction /public/Reports/chart.xaction admin",
      "wcdf /public/Sales/board.wcdf admin",
      "cdfde /public/Sales/board.cdfde admin",
      "cda /public/Sales/q.cda admin",
      "xaction /public/Sales/top10.xaction admin",
      "xcdf /home/suzy/Mine.XCDF suzy" ), paths( r ) );
    assertFalse( "an action sequence beside a dashboard isn't read", repo.read.contains( "/public/Sales/top10.xaction" ) );
    assertTrue( LegacyDashboardFiles.find( repo, LegacyDashboardFiles.PACKAGES ).installed() );
  }

  /** The repository names a folder in a RepositoryRequest by its id; asking by path finds nothing. */
  @Test
  public void theRepositorySearchAsksForChildrenByFolderId() {
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    RepositoryFile pub = new RepositoryFile.Builder( "id-public", "public" ).path( "/public" ).folder( true ).build();
    RepositoryFile dash = new RepositoryFile.Builder( "id-dash", "Sales.xcdf" ).path( "/public/Sales.xcdf" )
      .lastModificationDate( new Date( 0 ) ).build();
    when( repo.getFile( "/public" ) ).thenReturn( pub );
    when( repo.getChildren( any( RepositoryRequest.class ) ) ).thenAnswer( inv -> {
      RepositoryRequest req = inv.getArgument( 0 );
      if ( "id-public".equals( req.getPath() ) ) {
        return List.of( dash );
      }
      throw new IllegalStateException( "no folder with id " + req.getPath() );
    } );

    LegacyDashboardFiles.Result r = LegacyDashboardFiles.find( LegacyDashboardFiles.of( repo ), List.of() );

    assertEquals( List.of( "/public/Sales.xcdf" ),
      r.files().stream().map( LegacyDashboardFiles.Found::path ).collect( Collectors.toList() ) );
  }

  @Test
  public void stopsAtTheLimitAndSaysSo() {
    Repo repo = new Repo().add( "/public/many", null );
    for ( int i = 0; i < LegacyDashboardFiles.MAX_FILES + 5; i++ ) {
      repo.add( "/public/many/q" + i + ".cda", "x" );
    }
    LegacyDashboardFiles.Result r = LegacyDashboardFiles.find( repo, List.of() );
    assertTrue( r.truncated() );
    assertEquals( LegacyDashboardFiles.MAX_FILES, r.files().size() );
  }

  @Test
  public void csvQuotesAndDefusesCells() {
    LegacyDashboardFiles.Result r = new LegacyDashboardFiles.Result( false, List.of(
      new LegacyDashboardFiles.Found( "/public/a, b.wcdf", "wcdf", "=cmd", new Date( 0 ) ),
      new LegacyDashboardFiles.Found( "/public/q.cda", "cda", null, null ) ), false );
    assertEquals( "path,kind,owner,lastModified\n\"/public/a, b.wcdf\",wcdf,'=cmd,1970-01-01T00:00:00Z\n/public/q.cda,cda,,\n",
      LegacyDashboardFiles.csv( r ) );
  }
}
