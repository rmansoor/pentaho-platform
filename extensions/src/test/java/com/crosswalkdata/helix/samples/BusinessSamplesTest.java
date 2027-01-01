/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import com.crosswalkdata.platform.web.legacysamples.LegacySamples;
import com.crosswalkdata.platform.web.legacysamples.LegacySamplesTest;

/** The Legacy samples dialog's second set, the 1.0 business samples (CWBA-1124), on LegacySamplesTest's server. */
public class BusinessSamplesTest {
  static final String RETAIL = "/public/Retail";
  static final String TOP = RETAIL + "/Reports/Top Products.prpt";
  static final String SCORE = RETAIL + "/Reports/Store Scorecard.prpt";
  static final BusinessSamples.Business RETAIL_SET = new BusinessSamples.Business( "samples-retail", "Retail",
    new LegacySamples.Manifest( new LinkedHashMap<>( Map.of( TOP, List.of( "t2", "t1" ), SCORE, List.of( "s1" ) ) ),
      List.of( RETAIL + "/Reports", RETAIL ), List.of(), List.of( "Retail" ), List.of( "retail.xmi" ), "Retail", List.of(), "" ) );
  static final BusinessSamples.Business SAAS_SET = new BusinessSamples.Business( "samples-flowboard-saas", "Flowboard SaaS",
    new LegacySamples.Manifest( new LinkedHashMap<>(), List.of(), List.of(), List.of(), List.of(), "SaaS", List.of(), "" ) );

  private LegacySamplesTest.Fake businessServer() {
    LegacySamplesTest.Fake f = new LegacySamplesTest.Fake().folder( RETAIL ).folder( RETAIL + "/Reports" ).file( TOP, "t1" ).file( SCORE, "s1" );
    f.catalogs.clear();
    f.catalogs.add( "Retail" );
    f.domains.clear();
    f.domains.add( "retail.xmi" );
    return f;
  }

  @Test
  public void theBusinessSamplesGoAsShippedWithoutTheirDatabase() {
    LegacySamplesTest.Fake f = businessServer();
    LegacySamples.Report r = BusinessSamples.run( f, List.of( RETAIL_SET ), id -> false, true, false );
    assertTrue( r.applied() );
    assertTrue( f.done.contains( "file " + TOP ) );                         // an earlier version: as shipped
    assertTrue( f.done.contains( "file " + SCORE ) );
    assertTrue( f.done.contains( "folder " + RETAIL ) );
    assertTrue( f.done.containsAll( List.of( "catalog Retail", "domain retail.xmi", "connection Retail" ) ) );
    assertFalse( f.done.stream().anyMatch( d -> d.startsWith( "database" ) ) );
    assertFalse( r.items().stream().anyMatch( i -> i.kind().equals( "database" ) || i.kind().equals( "user" ) ) );
  }

  @Test
  public void anEditedBusinessSampleStaysAndSoDoesWhatItUses() {
    LegacySamplesTest.Fake f = businessServer();
    f.sha.put( TOP, "edited" );
    f.names.put( TOP, Set.of( "Retail" ) );
    BusinessSamples.run( f, List.of( RETAIL_SET ), id -> false, true, false );
    assertFalse( f.done.contains( "file " + TOP ) );
    assertTrue( f.done.contains( "file " + SCORE ) );
    assertFalse( f.done.contains( "folder " + RETAIL + "/Reports" ) );
    assertFalse( f.done.contains( "catalog Retail" ) );
  }

  @Test
  public void aBusinessWhosePackageIsInstalledIsLeftToThePackage() {
    LegacySamplesTest.Fake f = businessServer();
    LegacySamples.Report r = BusinessSamples.run( f, List.of( RETAIL_SET, SAAS_SET ),
      id -> id.equals( "samples-retail" ), true, false );
    assertTrue( f.done.stream().noneMatch( d -> d.contains( "Retail" ) ) );
    assertTrue( r.items().stream().anyMatch( i -> i.kind().equals( "package" ) && i.name().equals( "samples-retail" )
      && !i.remove() && i.reason().equals( BusinessSamples.PACKAGE_INSTALLED ) ) );
  }

  @Test
  public void theBusinessPreviewAndADryRunRemoveNothing() {
    LegacySamplesTest.Fake f = businessServer();
    LegacySamples.Report preview = BusinessSamples.run( f, List.of( RETAIL_SET ), id -> false, false, false );
    LegacySamples.Report dry = BusinessSamples.run( f, List.of( RETAIL_SET ), id -> false, true, true );
    assertTrue( preview.dryRun() );
    assertTrue( dry.dryRun() );
    assertEquals( preview.items(), dry.items() );
    assertTrue( f.done.isEmpty() );
  }

  @Test
  public void theShippedBusinessManifestHasTheThreeBusinesses() {
    List<BusinessSamples.Business> sets = BusinessSamples.shipped();
    assertEquals( List.of( "samples-flowboard-saas", "samples-meridian-health", "samples-retail" ),
      sets.stream().map( BusinessSamples.Business::packageId ).toList() );
    for ( BusinessSamples.Business s : sets ) {
      // CWBA-1122: each names the database its package declares
      assertEquals( s.packageId(), Map.of( "samples-flowboard-saas", "saas", "samples-meridian-health", "healthcare",
        "samples-retail", "retail" ).get( s.packageId() ), s.manifest().database() );
      assertTrue( s.packageId(), s.manifest().users().isEmpty() );
      assertFalse( s.packageId(), s.manifest().files().isEmpty() );
      assertTrue( s.packageId(), s.manifest().domains().stream().allMatch( d -> d.endsWith( ".xmi" ) ) );
      // the business folder goes last, after the folders in it
      String last = s.manifest().folders().get( s.manifest().folders().size() - 1 );
      assertTrue( s.packageId(), s.manifest().folders().stream().allMatch( x -> x.equals( last ) || x.startsWith( last + "/" ) ) );
    }
  }
}
