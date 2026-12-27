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



package org.pentaho.platform.web.servlet;

import mondrian.olap.DriverManager;
import mondrian.olap.MondrianException;
import mondrian.olap.Util;
import mondrian.rolap.RolapConnection;
import mondrian.xmla.XmlaException;
import mondrian.xmla.XmlaHandler;
import org.dom4j.Document;
import org.junit.After;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnitRunner;
import org.olap4j.OlapConnection;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.engine.services.solution.PentahoEntityResolver;
import org.pentaho.platform.plugin.action.mondrian.catalog.IMondrianCatalogService;
import org.pentaho.platform.plugin.action.mondrian.catalog.MondrianCatalog;
import org.pentaho.platform.plugin.action.mondrian.catalog.MondrianCatalogHelper;
import org.pentaho.platform.util.xml.dom4j.XmlDom4JHelper;

import jakarta.servlet.ServletConfig;
import java.sql.SQLException;
import java.util.Properties;
import java.util.List;
import java.util.concurrent.Callable;

import static junit.framework.TestCase.assertNotNull;
import static junit.framework.TestCase.fail;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@RunWith( MockitoJUnitRunner.class )
public class PentahoXmlaServletTest {
  private static final String DATASOURCE_XML =
    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
      + "<DataSources>\n"
      + "<DataSource>\n"
      + "<DataSourceName>Pentaho</DataSourceName>\n"
      + "<DataSourceDescription>Pentaho BI Platform Datasources</DataSourceDescription>\n"
      + "<URL>http://localhost:8080/pentaho/Xmla</URL>\n"
      + "<DataSourceInfo>Provider=mondrian</DataSourceInfo>\n"
      + "<ProviderName>PentahoXMLA</ProviderName>\n"
      + "<ProviderType>MDP</ProviderType>\n"
      + "<AuthenticationMode>Unauthenticated</AuthenticationMode>\n"
      + "<Catalogs>\n"
      + "<Catalog name=\"SampleData\">\n"
      + "<DataSourceInfo>DataSource=SampleData;Provider=mondrian;EnableXmla=False</DataSourceInfo>\n"
      + "<Definition>mondrian:/SampleData</Definition>\n"
      + "</Catalog>\n"
      + "<Catalog name=\"SteelWheels\">\n"
      + "<DataSourceInfo>DataSource=SampleData;Provider=mondrian;EnableXmla=\"false\"</DataSourceInfo>\n"
      + "<Definition>mondrian:/SteelWheels</Definition>\n"
      + "</Catalog>\n"
      + "<Catalog name=\"SteelWheels\">\n"
      + "<DataSourceInfo>DataSource=SampleData;Provider=mondrian;EnableXmla='false'</DataSourceInfo>\n"
      + "<Definition>mondrian:/SteelWheels</Definition>\n"
      + "</Catalog>\n"
      + "<Catalog name=\"FoodMart\">\n"
      + "<DataSourceInfo>DataSource=foodmart;EnableXmla=true;Provider=mondrian;Datasource=\"foodmart\";"
      + "overwrite=\"false\"</DataSourceInfo>\n"
      + "<Definition>mondrian:/FoodMart</Definition>\n"
      + "</Catalog>\n"
      + "<Catalog name=\"EnabledCatalog\">\n"
      + "<DataSourceInfo>DataSource=SampleData;Provider=mondrian;EnableXmla=True</DataSourceInfo>\n"
      + "<Definition>mondrian:/SampleData</Definition>\n"
      + "</Catalog>\n"
      + "</Catalogs>\n"
      + "</DataSource>\n"
      + "</DataSources>\n";

  @After
  public void tearDown() throws Exception {
    SecurityHelper.setMockInstance( null );
  }

  @Test
  public void testMakeContentFinderHandlesXmlaEnablement() throws Exception {
    ISecurityHelper securityHelper = mock( ISecurityHelper.class );
    SecurityHelper.setMockInstance( securityHelper );
    when( securityHelper.runAsSystem( any( ( Callable.class ) ) ) ).thenReturn( DATASOURCE_XML );

    Document content =
      XmlDom4JHelper.getDocFromString( new PentahoXmlaServlet().makeContentFinder( "fakeurl" ).getContent(),
        new PentahoEntityResolver() );

    assertEquals( 2, content.selectNodes( "/DataSources/DataSource/Catalogs/Catalog" ).size() );
    assertNotNull( content.selectNodes( "/DataSources/DataSource/Catalogs/Catalog[@name='EnabledCatalog']" ) );
    assertNotNull( content.selectNodes( "/DataSources/DataSource/Catalogs/Catalog[@name='FoodMart']" ) );
  }

  @Test
  public void leavesOutEveryCatalogWithXmlaOffWhereverTheFlagIs() throws Exception {
    // CWBA-1189: the import writes EnableXmla between the other properties; such a catalog was kept, and failed
    // discovery for every catalog when it was the default one
    ISecurityHelper securityHelper = mock( ISecurityHelper.class );
    SecurityHelper.setMockInstance( securityHelper );
    when( securityHelper.runAsSystem( any( ( Callable.class ) ) ) ).thenReturn(
      "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        + "<DataSources><DataSource><DataSourceName>Pentaho</DataSourceName>"
        + "<DataSourceDescription>Pentaho BI Platform Datasources</DataSourceDescription>"
        + "<URL>http://localhost:8080/pentaho/Xmla</URL><DataSourceInfo>Provider=mondrian</DataSourceInfo>"
        + "<ProviderName>PentahoXMLA</ProviderName><ProviderType>MDP</ProviderType>"
        + "<AuthenticationMode>Unauthenticated</AuthenticationMode><Catalogs>"
        + "<Catalog name=\"SaaS\"><DataSourceInfo>DataSource=\"SaaS\";EnableXmla=false;Provider=\"mondrian\""
        + "</DataSourceInfo><Definition>mondrian:/SaaS</Definition></Catalog>"
        + "<Catalog name=\"NoFlag\"><DataSourceInfo>DataSource=\"SaaS\";Provider=\"mondrian\"</DataSourceInfo>"
        + "<Definition>mondrian:/NoFlag</Definition></Catalog>"
        + "<Catalog name=\"Sales\"><DataSourceInfo>DataSource=\"Sales\";EnableXmla=\"true\";Provider=\"mondrian\""
        + "</DataSourceInfo><Definition>mondrian:/Sales</Definition></Catalog>"
        + "<Catalog name=\"Lookalike\"><DataSourceInfo>DataSource=\"NotEnableXmla=true\";Provider=mondrian"
        + "</DataSourceInfo><Definition>mondrian:/Lookalike</Definition></Catalog>"
        + "</Catalogs></DataSource></DataSources>" );

    Document content =
      XmlDom4JHelper.getDocFromString( new PentahoXmlaServlet().makeContentFinder( "cwba1189" ).getContent(),
        new PentahoEntityResolver() );

    List<?> left = content.selectNodes( "/DataSources/DataSource/Catalogs/Catalog/@name" );
    assertEquals( 1, left.size() );
    assertEquals( "Sales", ( (org.dom4j.Attribute) left.get( 0 ) ).getText() );
  }

  @Test
  public void discoveryWithNoCatalogOnXmlaSaysSo() throws Exception {
    // CWBA-1189: every catalog XMLA off (as the samples ship): a fault that says why, not "datasource not found"
    ISecurityHelper securityHelper = mock( ISecurityHelper.class );
    SecurityHelper.setMockInstance( securityHelper );
    when( securityHelper.runAsSystem( any( ( Callable.class ) ) ) ).thenReturn(
      DATASOURCE_XML.replace( "EnableXmla=true", "EnableXmla=false" ).replace( "EnableXmla=True", "EnableXmla=False" ) );
    PentahoXmlaServlet servlet = new PentahoXmlaServlet();
    ServletConfig config = mock( ServletConfig.class );
    assertFalse( servlet.anyXmlaCatalog( config ) );

    XmlaHandler.ConnectionFactory factory = servlet.createConnectionFactory( config );
    try {
      factory.getConnection( "Pentaho", null, null, new Properties() );
      fail( "discovery with no catalog on XMLA should fail" );
    } catch ( XmlaException e ) {
      assertEquals( PentahoXmlaServlet.NO_XMLA_CATALOG, e.getFaultString() );
      assertTrue( e.getCause().getMessage(), e.getCause().getMessage().endsWith( PentahoXmlaServlet.NO_XMLA_CATALOG ) );
    }
  }

  @Test
  public void xmlaIsOnOnlyWhenEnableXmlaIsTrue() {
    assertTrue( PentahoXmlaServlet.xmlaEnabled( "DataSource=a;EnableXmla=true;Provider=mondrian" ) );
    assertTrue( PentahoXmlaServlet.xmlaEnabled( "EnableXmla=\"TRUE\"" ) );
    assertTrue( PentahoXmlaServlet.xmlaEnabled( "Provider=mondrian; enablexmla = 'true' " ) );
    assertFalse( PentahoXmlaServlet.xmlaEnabled( "DataSource=a;EnableXmla=false;Provider=mondrian" ) );
    assertFalse( PentahoXmlaServlet.xmlaEnabled( "DataSource=a;Provider=mondrian" ) );
    assertFalse( PentahoXmlaServlet.xmlaEnabled( "DataSource=a;EnableXmla=trueish" ) );
    assertFalse( PentahoXmlaServlet.xmlaEnabled( "DataSource=NotEnableXmla=true" ) );
    assertFalse( PentahoXmlaServlet.xmlaEnabled( null ) );
  }

  @Test
  public void testInvalidDataSourceInfo() throws Exception {
    ISecurityHelper securityHelper = mock( ISecurityHelper.class );
    SecurityHelper.setMockInstance( securityHelper );
    when( securityHelper.runAsSystem( any( ( Callable.class ) ) ) ).thenReturn(
      "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        + "<DataSources>\n"
        + "<DataSource>\n"
        + "<DataSourceName>Pentaho</DataSourceName>\n"
        + "<DataSourceDescription>Pentaho BI Platform Datasources</DataSourceDescription>\n"
        + "<URL>http://localhost:8080/pentaho/Xmla</URL>\n"
        + "<DataSourceInfo>Provider=mondrian</DataSourceInfo>\n"
        + "<ProviderName>PentahoXMLA</ProviderName>\n"
        + "<ProviderType>MDP</ProviderType>\n"
        + "<AuthenticationMode>Unauthenticated</AuthenticationMode>\n"
        + "<Catalogs>\n"
        + "<Catalog name=\"SampleData\">\n"
        + "<DataSourceInfo></DataSourceInfo>\n"
        + "<Definition>mondrian:/SampleData</Definition>\n"
        + "</Catalog>\n"
        + "</Catalogs>\n"
        + "</DataSource>\n"
        + "</DataSources>\n"
    );

    try {
      // should throw
      new PentahoXmlaServlet().makeContentFinder( "fakeurl" ).getContent();
    } catch ( MondrianException e ) {
      assertTrue( e.getCause().getCause().getMessage().contains( "DataSourceInfo not defined for SampleData" ) );
      return;
    }

    fail( "Did not throw expected exception." );
  }

  @Test
  public void createConnectionFactory() throws Exception {
    ISecurityHelper securityHelper = mock( ISecurityHelper.class );
    SecurityHelper.setMockInstance( securityHelper );
    when( securityHelper.runAsSystem( any( ( Callable.class ) ) ) ).thenReturn( DATASOURCE_XML );

    IMondrianCatalogService catalogService = mock( MondrianCatalogHelper.class );
    MondrianCatalog mondrianCatalog = mock( MondrianCatalog.class );
    when( mondrianCatalog.getDataSourceInfo() ).thenReturn( "DataSource=foo" );

    doReturn( mondrianCatalog ).when( catalogService ).getCatalog( nullable( String.class ), any() );

    try ( MockedStatic<DriverManager> driverManagerMock = Mockito.mockStatic( DriverManager.class ) ) {
      driverManagerMock.when( () -> DriverManager.getConnection( nullable( String.class ), any() ) )
        .thenReturn( mock( RolapConnection.class ) );

      PentahoSystem.registerObject( catalogService );

      PentahoXmlaServlet xmlaServlet = spy( new PentahoXmlaServlet() );

      XmlaHandler.ConnectionFactory connectionFactory =
        xmlaServlet.createConnectionFactory( mock( ServletConfig.class ) );

      Properties properties = new Properties();
      properties.put( "DataSource", "bogus" );

      try {
        connectionFactory.getConnection( "SampleData", "SampleData", "baz", properties );
      } catch ( MondrianException exception ) {
        //ignored
      }

      try {
        connectionFactory.getConnection( "SampleData", "SampleData", "baz", properties );
      } catch ( MondrianException exception ) {
        //ignored
      }

      // We verify that only one Catalog Locator is created for multiple requests
      verify( xmlaServlet, times( 1 ) ).makeCatalogLocator( any() );
    }
  }

  @Test
  public void requestsGoThroughTheDetailRowsHandler() throws Exception {
    ISecurityHelper securityHelper = mock( ISecurityHelper.class );
    SecurityHelper.setMockInstance( securityHelper );
    when( securityHelper.runAsSystem( any( ( Callable.class ) ) ) ).thenReturn( DATASOURCE_XML );

    PentahoXmlaServlet xmlaServlet = new PentahoXmlaServlet();
    xmlaServlet.createConnectionFactory( mock( ServletConfig.class ) );

    XmlaHandler handler = xmlaServlet.getXmlaHandler();
    assertTrue( handler instanceof DetailRowsXmlaHandler );
    assertEquals( handler, xmlaServlet.getXmlaHandler() );
  }

  @Test
  public void testIfConnectionIsXMLANotEnabled() throws Exception {
    OlapConnection connection = mock( OlapConnection.class );
    RolapConnection rc = mock( RolapConnection.class );
    doReturn( rc ).when( connection ).unwrap( RolapConnection.class );

    Util.PropertyList propertyList = new Util.PropertyList();
    propertyList.put( "EnableXmla", "false" );
    when( rc.getConnectInfo() ).thenReturn( propertyList );
    when( rc.getCatalogName() ).thenReturn( "SteelWheels" );

    PentahoXmlaServlet xmlaServlet = spy( new PentahoXmlaServlet() );

    try {
      xmlaServlet.checkIfXMLAEnabled( connection );
      Assert.fail();
    } catch ( Exception e ) {
      assertTrue( e instanceof XmlaException );
    }

    verify( connection, times( 1 ) ).unwrap( RolapConnection.class );
    verify( rc, times( 1 ) ).getConnectInfo();
    verify( rc, times( 1 ) ).getCatalogName();
  }

  @Test
  public void testIfConnectionIsXMLANotEnabledButDontExistProperty() throws Exception {
    OlapConnection connection = mock( OlapConnection.class );
    RolapConnection rc = mock( RolapConnection.class );
    doReturn( rc ).when( connection ).unwrap( RolapConnection.class );

    when( rc.getConnectInfo() ).thenReturn( new Util.PropertyList() );
    when( rc.getCatalogName() ).thenReturn( "SteelWheels" );

    PentahoXmlaServlet xmlaServlet = spy( new PentahoXmlaServlet() );

    try {
      xmlaServlet.checkIfXMLAEnabled( connection );
      Assert.fail();
    } catch ( Exception e ) {
      assertTrue( e instanceof XmlaException );
    }

    verify( connection, times( 1 ) ).unwrap( RolapConnection.class );
    verify( rc, times( 1 ) ).getConnectInfo();
    verify( rc, times( 1 ) ).getCatalogName();
  }

  @Test
  public void testIfConnectionCheckIfXMLAEnabled() throws Exception {
    OlapConnection connection = mock( OlapConnection.class );
    RolapConnection rc = mock( RolapConnection.class );
    doReturn( rc ).when( connection ).unwrap( RolapConnection.class );

    Util.PropertyList propertyList = new Util.PropertyList();
    propertyList.put( "EnableXmla", "true" );
    when( rc.getConnectInfo() ).thenReturn( propertyList );

    PentahoXmlaServlet xmlaServlet = spy( new PentahoXmlaServlet() );
    xmlaServlet.checkIfXMLAEnabled( connection );

    verify( connection, times( 1 ) ).unwrap( RolapConnection.class );
    verify( rc, times( 1 ) ).getConnectInfo();
    verify( rc, times( 0 ) ).getCatalogName();
  }

  @Test
  public void testIfConnectionCheckIfXMLAEnabledException() throws Exception {
    OlapConnection connection = mock( OlapConnection.class );
    RolapConnection rc = mock( RolapConnection.class );
    doThrow( SQLException.class ).when( connection ).unwrap( RolapConnection.class );

    PentahoXmlaServlet xmlaServlet = spy( new PentahoXmlaServlet() );
    xmlaServlet.checkIfXMLAEnabled( connection );

    verify( connection, times( 1 ) ).unwrap( RolapConnection.class );
    verify( rc, times( 0 ) ).getConnectInfo();
    verify( rc, times( 0 ) ).getCatalogName();
  }
}
