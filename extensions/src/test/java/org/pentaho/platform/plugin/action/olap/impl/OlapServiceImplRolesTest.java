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

package org.pentaho.platform.plugin.action.olap.impl;

import mondrian.olap.MondrianServer;
import org.junit.Before;
import org.junit.Test;
import org.olap4j.OlapConnection;
import org.olap4j.metadata.Cube;
import org.olap4j.metadata.NamedList;
import org.olap4j.metadata.Schema;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.PentahoAccessControlException;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.plugin.action.olap.IOlapService;
import org.pentaho.platform.plugin.services.importexport.legacy.MondrianCatalogRepositoryHelper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The cube list leaves out the cubes that the user's Mondrian roles refuse; the cached list is made without roles.
 */
public class OlapServiceImplRolesTest {

  private final IPentahoSession user = new StandaloneSession( "suzy" );
  private final List<IOlapService.Catalog> cache = new ArrayList<>();
  private final MondrianCatalogRepositoryHelper helper = mock( MondrianCatalogRepositoryHelper.class );
  private OlapServiceImpl service;

  @Before
  public void setUp() throws Exception {
    cache.add( catalog( "Sales", "Orders", "Budget" ) );
    cache.add( catalog( "Open", "Visits" ) );
    when( helper.getOlap4jServers() ).thenReturn( Collections.emptyList() );
    service = spy( new OlapServiceImpl( mock( IUnifiedRepository.class ), mock( MondrianServer.class ) ) );
    service.setHelper( helper );
    doNothing().when( service ).initCache( any() );
    doReturn( cache ).when( service ).getCache( any() );
    doReturn( true ).when( service ).hasAccess( anyString(), any(), any() );
    doReturn( new String[ 0 ] ).when( service ).mondrianRoles( anyString(), any() );
  }

  private static IOlapService.Catalog catalog( String name, String... cubes ) {
    IOlapService.Catalog c = new IOlapService.Catalog( name, new ArrayList<>() );
    IOlapService.Schema s = new IOlapService.Schema( name, c, new ArrayList<>(), Arrays.asList( "Administrator", "West" ) );
    for ( String cube : cubes ) {
      s.cubes.add( new IOlapService.Cube( cube, cube + " caption", s ) );
    }
    c.schemas.add( s );
    return c;
  }

  /** A connection whose schema shows only these cubes, as Mondrian does for a role. */
  @SuppressWarnings( "unchecked" )
  private OlapConnection connection( String schema, String... cubes ) throws Exception {
    NamedList<Cube> list = mock( NamedList.class );
    for ( String name : cubes ) {
      when( list.get( name ) ).thenReturn( mock( Cube.class ) );
    }
    Schema s = mock( Schema.class );
    when( s.getCubes() ).thenReturn( list );
    NamedList<Schema> schemas = mock( NamedList.class );
    when( schemas.get( schema ) ).thenReturn( s );
    OlapConnection c = mock( OlapConnection.class );
    when( c.getOlapSchemas() ).thenReturn( schemas );
    return c;
  }

  private static List<String> cubes( List<IOlapService.Catalog> catalogs ) {
    return catalogs.stream().flatMap( c -> c.schemas.stream() ).flatMap( s -> s.cubes.stream() )
      .map( k -> k.schema.catalog.name + "/" + k.name + " (" + k.caption + ")" ).collect( Collectors.toList() );
  }

  @Test
  public void aCubeTheRolesRefuseIsNotListed() throws Exception {
    doReturn( new String[] { "West" } ).when( service ).mondrianRoles( "Sales", user );
    OlapConnection sales = connection( "Sales", "Orders" );
    doReturn( sales ).when( service ).getConnection( "Sales", user );

    List<IOlapService.Catalog> listed = service.getCatalogs( user );

    assertEquals( Arrays.asList( "Sales/Orders (Orders caption)", "Open/Visits (Visits caption)" ), cubes( listed ) );
    assertEquals( Arrays.asList( "Administrator", "West" ), listed.get( 0 ).schemas.get( 0 ).roleNames );
    assertSame( listed.get( 0 ), listed.get( 0 ).schemas.get( 0 ).catalog );
    verify( sales ).close();
    verify( service, never() ).getConnection( "Open", user ); // no role there: nothing to ask
    assertEquals( "the cached list is unchanged", 2, cache.get( 0 ).schemas.get( 0 ).cubes.size() );
  }

  @Test
  public void withoutRolesTheListIsTheCachedOne() throws Exception {
    List<IOlapService.Catalog> listed = service.getCatalogs( user );
    assertSame( cache.get( 0 ), listed.get( 0 ) );
    assertSame( cache.get( 1 ), listed.get( 1 ) );
    verify( service, never() ).getConnection( anyString(), any() );
  }

  @Test
  public void aListThatCantBeLimitedStaysAsItWas() throws Exception {
    doReturn( new String[] { "West" } ).when( service ).mondrianRoles( anyString(), any() );
    doThrow( new RuntimeException( "no connection" ) ).when( service ).getConnection( "Sales", user );
    doThrow( new PentahoAccessControlException( "no roles" ) ).when( service ).mondrianRoles( "Open", user );

    assertEquals( Arrays.asList( "Sales/Orders (Orders caption)", "Sales/Budget (Budget caption)", "Open/Visits (Visits caption)" ),
      cubes( service.getCatalogs( user ) ) );
  }

  @Test
  public void remoteCatalogsAreNotAsked() throws Exception {
    when( helper.getOlap4jServers() ).thenReturn( Collections.singletonList( "Sales" ) );
    doReturn( new String[] { "West" } ).when( service ).mondrianRoles( anyString(), any() );
    doReturn( connection( "Open" ) ).when( service ).getConnection( "Open", user );

    assertEquals( Arrays.asList( "Sales/Orders (Orders caption)", "Sales/Budget (Budget caption)" ), cubes( service.getCatalogs( user ) ) );
    verify( service, never() ).getConnection( "Sales", user );
  }
}
