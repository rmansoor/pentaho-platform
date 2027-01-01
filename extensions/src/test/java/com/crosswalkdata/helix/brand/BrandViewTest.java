/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.util.Map;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The public and bootstrap views of a brand (CWBA-1483). */
public class BrandViewTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final ObjectMapper JSON = new ObjectMapper();
  BrandService service;

  @Before
  public void setUp() throws Exception {
    BrandContractTest.load();
    service = new BrandService( tmp.getRoot().toPath().resolve( "helix-brand" ), BrandStore.DEFAULT_TENANT,
      new BrandServiceTest.TestClock(), new BrandValidator() );
  }

  @Test
  public void theBootstrapBlockAddsTheGroupsThatArentPublic() throws Exception {
    service.importZip( new ByteArrayInputStream( BrandZipTest.zip( BrandZipTest.sampleEntries( "acme-analytics" ),
      false ) ), "admin", false );
    service.publish( "admin", null );
    JsonNode sample = BrandContractTest.sample( "acme-analytics" );
    Map<String, Object> user = BrandView.bootstrapView( service.published(), service.tokenMap(), "/pentaho", null,
      false );
    JsonNode b = JSON.valueToTree( user );
    assertEquals( sample.path( "email" ).path( "senderName" ), b.path( "email" ).path( "senderName" ) );
    assertEquals( sample.path( "reports" ).path( "pdfCreator" ), b.path( "reports" ).path( "pdfCreator" ) );
    assertTrue( b.path( "reports" ).path( "companyLogo" ).asText().startsWith( "/pentaho/api/helix/brand/assets/" ) );
    assertEquals( sample.path( "layout" ).path( "railCollapsed" ).asBoolean( false ),
      b.path( "layout" ).path( "railCollapsed" ).asBoolean() );
    assertTrue( b.has( "problem" ) && b.path( "problem" ).isNull() );
    assertFalse( b.has( "localized" ) );
  }

  @Test
  public void theProblemIsShownOnlyToManagers() throws Exception {
    java.nio.file.Path folder = tmp.getRoot().toPath().resolve( "helix-brand" ).resolve( "default" );
    java.nio.file.Files.createDirectories( folder );
    java.nio.file.Files.writeString( folder.resolve( "current.json" ), "{broken" );
    service.refresh();
    assertNull( BrandView.bootstrapView( service.published(), service.tokenMap(), "/p", null, false ).get( "problem" ) );
    assertEquals( BrandService.UNREADABLE,
      BrandView.bootstrapView( service.published(), service.tokenMap(), "/p", null, true ).get( "problem" ) );
  }

  @Test
  public void languagesFallBackFromRegionToLanguageToTopLevel() throws Exception {
    JsonNode brand = JSON.readTree( "{\"schema\":1,\"localized\":{\"de\":{\"name\":\"De\"},\"pt-BR\":{\"name\":\"Br\"}}}" );
    assertEquals( "De", BrandView.localized( brand, "de-AT" ).path( "name" ).asText() );
    assertEquals( "De", BrandView.localized( brand, "de_DE" ).path( "name" ).asText() );
    assertEquals( "Br", BrandView.localized( brand, "pt-BR" ).path( "name" ).asText() );
    assertTrue( BrandView.localized( brand, "pt-PT" ).isMissingNode() );
    assertTrue( BrandView.localized( brand, null ).isMissingNode() );
  }
}
