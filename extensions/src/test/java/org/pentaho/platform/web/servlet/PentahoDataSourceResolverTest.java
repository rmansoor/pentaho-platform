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


package org.pentaho.platform.web.servlet;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.data.IDBDatasourceService;
import org.pentaho.platform.engine.services.connection.datasource.dbcp.DialectNotAvailableException;
import org.pentaho.test.platform.engine.core.MicroPlatform;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-869: a data source with no dialect fails each lookup, but is reported once. */
public class PentahoDataSourceResolverTest {

  private MicroPlatform mp;
  private IDBDatasourceService service;

  @Before
  public void setUp() throws Exception {
    PentahoDataSourceResolver.WARNED_NO_DIALECT.clear();
    service = mock( IDBDatasourceService.class );
    when( service.getDSUnboundName( "SampleData" ) ).thenReturn( "SampleData" );
    when( service.getDataSource( "SampleData" ) ).thenThrow(
      new DialectNotAvailableException( "No dialect information is available." ) );
    mp = new MicroPlatform( "src/test/resources/solution" );
    mp.defineInstance( IDBDatasourceService.class, service );
    mp.start();
  }

  @After
  public void tearDown() {
    mp.stop();
  }

  @Test
  public void aDataSourceWithNoDialectFailsEachLookupButIsReportedOnce() throws Exception {
    PentahoDataSourceResolver resolver = new PentahoDataSourceResolver();
    for ( int i = 0; i < 3; i++ ) {
      try {
        resolver.lookup( "SampleData" );
        fail( "expected the lookup to fail" );
      } catch ( DialectNotAvailableException expected ) {
        // the catalog is skipped
      }
    }
    assertEquals( 1, PentahoDataSourceResolver.WARNED_NO_DIALECT.size() );
    assertTrue( PentahoDataSourceResolver.WARNED_NO_DIALECT.contains( "SampleData" ) );
    // no fall-back lookup by the bound name: it would fail the same way
    verify( service, times( 3 ) ).getDataSource( "SampleData" );
  }
}
