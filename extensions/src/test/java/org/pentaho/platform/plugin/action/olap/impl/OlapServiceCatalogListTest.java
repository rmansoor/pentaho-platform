/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.action.olap.impl;

import mondrian.olap.MondrianServer;
import org.junit.Test;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.plugin.action.olap.IOlapService;
import org.pentaho.platform.plugin.services.importexport.legacy.MondrianCatalogRepositoryHelper;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/** CWBA-1076: the OLAP service's own list of catalogs follows catalogs added and removed. */
public class OlapServiceCatalogListTest {

  private final IPentahoSession session = new StandaloneSession( "admin" );

  private OlapServiceImpl service() {
    OlapServiceImpl service = spy( new OlapServiceImpl( mock( IUnifiedRepository.class ), mock( MondrianServer.class ) ) );
    doNothing().when( service ).resetCache( any() );
    return service;
  }

  // Asked from outside (the Mondrian catalog service), the list is forgotten, to be read again when next needed
  @Test
  public void forgettingTheCatalogListResetsTheCache() {
    OlapServiceImpl service = service();
    service.forgetCatalogList( session );
    verify( service ).resetCache( session );
  }

  // A catalog removed through the service leaves the list too
  @Test
  public void removingACatalogResetsTheCache() {
    OlapServiceImpl service = service();
    MondrianCatalogRepositoryHelper helper = mock( MondrianCatalogRepositoryHelper.class );
    service.setHelper( helper );
    doReturn( true ).when( service ).hasAccess( any(), any(), any() );
    doReturn( List.of( "Sales" ) ).when( service ).getCatalogNames( session );

    service.removeCatalog( "Sales", session );

    verify( helper ).deleteCatalog( "Sales" );
    verify( service ).resetCache( session );
  }

  // An implementation that keeps no list has nothing to forget
  @Test
  public void theDefaultForgetsNothing() {
    IOlapService other = mock( IOlapService.class, org.mockito.Mockito.CALLS_REAL_METHODS );
    other.forgetCatalogList( session );
  }
}
