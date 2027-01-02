/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.action.olap.impl;

import mondrian.olap.MondrianServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.olap4j.OlapConnection;
import org.olap4j.metadata.Cube;
import org.olap4j.metadata.NamedList;
import org.olap4j.metadata.Schema;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.plugin.action.olap.IOlapService;
import org.pentaho.platform.plugin.action.olap.IOlapServiceException;
import org.pentaho.platform.plugin.services.importexport.legacy.MondrianCatalogRepositoryHelper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * CWBA-544: the shared list of catalogs and cubes doesn't depend on the roles of whoever builds it.
 */
public class OlapServiceImplCacheTest {

  private final IPentahoSession editor = new StandaloneSession( "editor" );
  private final List<IOlapService.Catalog> cache = new ArrayList<>();
  private final MondrianCatalogRepositoryHelper helper = mock( MondrianCatalogRepositoryHelper.class );
  private final MondrianServer server = mock( MondrianServer.class );
  private OlapServiceImpl service;

  @Before
  public void setUp() throws Exception {
    PentahoSessionHolder.setSession( new StandaloneSession( "system" ) );
    when( helper.getHostedCatalogs() ).thenReturn( Collections.singletonList( "Editors Model" ) );
    when( helper.getOlap4jServers() ).thenReturn( Collections.emptyList() );
    when( helper.hasAccess( anyString(), any(), any() ) ).thenReturn( true );
    service = spy( new OlapServiceImpl( mock( IUnifiedRepository.class ), server ) );
    service.setHelper( helper );
    doReturn( cache ).when( service ).getCache( any() );
    doReturn( server ).when( service ).getServer();
    // the role mapper refuses whoever has none of the model's roles, and the user who builds the cache has none of them
    doThrow( new IOlapServiceException( "Access is denied because the roles of this user don't correspond to any present "
      + "in the Mondrian schema requested." ) ).when( service ).getConnection( anyString(), any() );
    OlapConnection connection = connection( "Editors Model", "Orders", "Budget" );
    when( server.getConnection( eq( OlapServiceImpl.DATASOURCE_NAME ), eq( "Editors Model" ), isNull(), any( Properties.class ) ) )
      .thenReturn( connection );
  }

  @After
  public void tearDown() {
    PentahoSessionHolder.removeSession();
  }

  @SuppressWarnings( "unchecked" )
  private static OlapConnection connection( String schemaName, String... cubeNames ) throws Exception {
    List<Cube> cubes = new ArrayList<>();
    for ( String name : cubeNames ) {
      Cube cube = mock( Cube.class );
      when( cube.getName() ).thenReturn( name );
      when( cube.getCaption() ).thenReturn( name );
      cubes.add( cube );
    }
    NamedList<Cube> cubeList = mock( NamedList.class );
    when( cubeList.iterator() ).thenAnswer( i -> cubes.iterator() );
    Schema schema = mock( Schema.class );
    when( schema.getName() ).thenReturn( schemaName );
    when( schema.getCubes() ).thenReturn( cubeList );
    NamedList<Schema> schemas = mock( NamedList.class );
    when( schemas.iterator() ).thenAnswer( i -> Collections.singletonList( schema ).iterator() );
    OlapConnection connection = mock( OlapConnection.class );
    when( connection.getOlapSchemas() ).thenReturn( schemas );
    when( connection.getAvailableRoleNames() ).thenReturn( Arrays.asList( "Editors" ) );
    return connection;
  }

  @Test
  public void aModelWithoutTheBuildersRolesIsListed() {
    List<String> cubes = service.getCatalogs( editor ).stream().flatMap( c -> c.schemas.stream() )
      .flatMap( s -> s.cubes.stream() ).map( c -> c.schema.catalog.name + "/" + c.name ).collect( Collectors.toList() );
    assertEquals( Arrays.asList( "Editors Model/Orders", "Editors Model/Budget" ), cubes );
    assertEquals( Collections.singletonList( "Editors" ), service.getCatalogs( editor ).get( 0 ).schemas.get( 0 ).roleNames );
  }

  // CWBA-1076: a rebuilt list reads Mondrian's catalogs afresh, so a model published moments ago is opened, not left out
  @Test
  public void rebuildingTheListFirstHasMondrianReadItsCatalogsAgain() throws Exception {
    org.mockito.InOrder order = org.mockito.Mockito.inOrder( service, server );
    service.getCatalogs( editor );
    order.verify( service ).forgetMondrianView();
    order.verify( server ).getConnection( eq( OlapServiceImpl.DATASOURCE_NAME ), eq( "Editors Model" ), isNull(),
      any( Properties.class ) );

    // a list already built is used as it is: Mondrian's view is left alone
    service.getCatalogs( editor );
    org.mockito.Mockito.verify( service, org.mockito.Mockito.times( 1 ) ).forgetMondrianView();
  }
}
