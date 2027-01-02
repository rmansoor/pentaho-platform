/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package mondrian.server;

import mondrian.olap.MondrianServer;
import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * CWBA-1076: a catalog published after Mondrian read its catalogs is unknown to it until the view is forgotten, which
 * Mondrian's own timer does only every few seconds.
 */
public class RepositoryViewsTest {

  private final AtomicReference<String> content = new AtomicReference<>( datasources( "Retail" ) );
  private MondrianServer server;

  @After
  public void shutdown() {
    if ( server != null ) {
      server.shutdown();
    }
  }

  static String datasources( String... catalogs ) {
    StringBuilder xml = new StringBuilder( "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<DataSources><DataSource>"
      + "<DataSourceName>Pentaho</DataSourceName><DataSourceDescription>Pentaho BI Platform Datasources</DataSourceDescription>"
      + "<URL>http://localhost/Xmla</URL><DataSourceInfo>Provider=mondrian</DataSourceInfo>"
      + "<ProviderName>PentahoXMLA</ProviderName><ProviderType>MDP</ProviderType>"
      + "<AuthenticationMode>Unauthenticated</AuthenticationMode><Catalogs>" );
    for ( String c : catalogs ) {
      xml.append( "<Catalog name=\"" ).append( c ).append( "\"><DataSourceInfo>Provider=mondrian;DataSource=" ).append( c )
        .append( "</DataSourceInfo><Definition>mondrian:/" ).append( c ).append( "</Definition></Catalog>" );
    }
    return xml.append( "</Catalogs></DataSource></DataSources>" ).toString();
  }

  private List<String> catalogs() {
    return new ArrayList<>( server.getRepository().getCatalogNames( null, "Pentaho" ) );
  }

  @Test
  public void aCatalogPublishedAfterMondrianReadItsListIsKnownOnceTheViewIsForgotten() {
    server = MondrianServer.createWithRepository( new RepositoryContentFinder() {
      @Override public String getContent() {
        return content.get();
      }

      @Override public void shutdown() {
      }
    }, url -> url );
    assertEquals( List.of( "Retail" ), catalogs() );

    content.set( datasources( "Retail", "E2E Retail Roles" ) );
    assertEquals( "Mondrian still has its earlier view", List.of( "Retail" ), catalogs() );

    assertTrue( RepositoryViews.forget( server ) );
    assertEquals( List.of( "Retail", "E2E Retail Roles" ), catalogs() );
  }

  @Test
  public void noServerOrAnotherKindOfRepositoryIsLeftAlone() {
    assertFalse( RepositoryViews.forget( null ) );
    MondrianServer other = mock( MondrianServer.class );
    when( other.getRepository() ).thenReturn( mock( Repository.class ) );
    assertFalse( RepositoryViews.forget( other ) );
  }
}
