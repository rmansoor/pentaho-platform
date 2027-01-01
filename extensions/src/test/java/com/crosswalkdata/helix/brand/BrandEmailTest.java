/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.crosswalkdata.platform.email.EmailBrand;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The published brand in e-mails (CWBA-1486). */
public class BrandEmailTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  BrandService service;
  BrandEmail email;

  @Before
  public void setUp() throws Exception {
    BrandContractTest.load();
    service = new BrandService( tmp.getRoot().toPath().resolve( "helix-brand" ), BrandStore.DEFAULT_TENANT,
      new BrandServiceTest.TestClock(), new BrandValidator() );
    email = new BrandEmail( service::published );
  }

  @After
  public void tearDown() {
    EmailBrand.setProvider( null );
  }

  void publish( String sample ) throws Exception {
    service.importZip( new ByteArrayInputStream( BrandZipTest.zip( BrandZipTest.sampleEntries( sample ), false ) ),
      "admin", false );
    service.publish( "admin", null );
  }

  @Test
  public void theHelixDefaultGivesNothing() {
    assertNull( email.productName() );
    assertNull( email.senderName() );
    assertNull( email.footer() );
    EmailBrand.setProvider( email );
    assertEquals( "Helix", EmailBrand.senderName( "{product}" ) );
    assertEquals( "Body", EmailBrand.withFooter( "Body" ) );
  }

  @Test
  public void aPackWithEmailFieldsGivesSenderAndFooter() throws Exception {
    publish( "acme-analytics" );
    assertEquals( "Acme Analytics", email.productName() );
    assertEquals( "Acme Analytics", email.senderName() );
    assertEquals( "Sent by Acme Analytics.", email.footer() );
    EmailBrand.setProvider( email );
    assertEquals( "Acme Analytics", EmailBrand.senderName( "{product}" ) );
    assertEquals( "Body\n\n-- \nSent by Acme Analytics.", EmailBrand.withFooter( "Body" ) );
  }

  @Test
  public void aPackWithoutEmailFieldsSendsInItsName() throws Exception {
    publish( "lakeside-health" );
    assertNull( email.senderName() );
    assertNull( email.footer() );
    EmailBrand.setProvider( email );
    assertEquals( "Lakeside Health Insights", EmailBrand.senderName( "{product}" ) );
    assertEquals( "Body", EmailBrand.withFooter( "Body" ) );
  }

  @Test
  public void aBrokenBrandGivesHelix() {
    EmailBrand.setProvider( new BrandEmail( () -> {
      throw new IllegalStateException( "no server" );
    } ) );
    assertEquals( "Helix", EmailBrand.senderName( "{product}" ) );
  }

  /** The server finds this provider through META-INF/services. */
  @Test
  public void theServerFindsTheBrandForEmails() {
    List<String> found = new ArrayList<>();
    for ( EmailBrand.Provider p : ServiceLoader.load( EmailBrand.Provider.class ) ) {
      found.add( p.getClass().getName() );
    }
    assertEquals( List.of( BrandEmail.class.getName() ), found );
    // outside a running server the brand can't be read: e-mails stay Helix's own
    EmailBrand.setProvider( null );
    assertEquals( "Helix", EmailBrand.senderName( "{product}" ) );
    assertTrue( EmailBrand.footer() == null );
  }
}
