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

package org.pentaho.platform.web.legacysamples;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWBA-525 step 5: one test per rule of the old samples' clean-up. */
public class LegacySamplesTest {

  static final String SW = "/public/Steel Wheels";
  static final String REPORTS = SW + "/Reports";
  static final String SALES = REPORTS + "/Product Sales.prpt";
  static final String INVOICE = REPORTS + "/Invoice.prpt";
  static final String KTR = SW + "/Data Integration/sample.ktr";
  static final String DASHBOARD = SW + "/Dashboards/CTools_dashboard.cda";

  static final LegacySamples.Manifest MANIFEST = new LegacySamples.Manifest(
    new LinkedHashMap<>( Map.of( SALES, List.of( "aa", "ab" ), INVOICE, List.of( "bb" ), KTR, List.of( "kk" ) ) ),
    List.of( REPORTS, SW + "/Data Integration", SW ), List.of( SW + "/Dashboards" ),
    List.of( "SteelWheels", "SampleData" ), List.of( "steel-wheels.xmi" ), "SampleData",
    List.of( "suzy", "pat" ), "sampledata" );

  /** A server, as the clean-up sees it; records what it was told to do. */
  static class Fake implements LegacySamples.Environment {
    final Map<String, LegacySamples.Entry> entries = new LinkedHashMap<>();
    final Map<String, String> sha = new HashMap<>();
    final Map<String, Set<String>> names = new HashMap<>(); // file -> names it mentions
    final Map<String, String> owners = new HashMap<>();
    List<LegacySamples.Schedule> schedules = new ArrayList<>();
    boolean scheduler = true;
    final List<String> catalogs = new ArrayList<>( List.of( "SteelWheels", "SampleData" ) );
    final List<String> domains = new ArrayList<>( List.of( "steel-wheels.xmi" ) );
    final List<String> otherModelsOnConnection = new ArrayList<>();
    boolean connection = true;
    final List<String> referrers = new ArrayList<>();
    RuntimeException connectionRefuses;
    List<String> dbFiles = new ArrayList<>( List.of( "data/hsqldb/sampledatadb.script" ) );
    final Map<String, Optional<Boolean>> users = new LinkedHashMap<>();
    final List<String> done = new ArrayList<>();
    final List<String> audit = new ArrayList<>();

    Fake file( String path, String sha256 ) {
      entries.put( path, new LegacySamples.Entry( path, false, "admin", 1, 1 ) );
      if ( sha256 != null ) {
        sha.put( path, sha256 );
      }
      return this;
    }

    Fake folder( String path ) {
      entries.put( path, new LegacySamples.Entry( path, true, "admin", 1, 1 ) );
      return this;
    }

    @Override public Optional<LegacySamples.Entry> entry( String path ) {
      return Optional.ofNullable( entries.get( path ) );
    }

    @Override public List<String> children( String folder ) {
      return entries.keySet().stream()
        .filter( p -> p.startsWith( folder + "/" ) && p.indexOf( '/', folder.length() + 1 ) < 0 ).toList();
    }

    @Override public Optional<String> sha256( String path ) {
      return Optional.ofNullable( sha.get( path ) );
    }

    @Override public Map<String, List<String>> uses( Collection<String> wanted, Set<String> except ) {
      Map<String, List<String>> out = new LinkedHashMap<>();
      names.forEach( ( file, ns ) -> {
        if ( !except.contains( file ) ) {
          for ( String n : ns ) {
            if ( wanted.contains( n ) ) {
              out.computeIfAbsent( n, k -> new ArrayList<>() ).add( file );
            }
          }
        }
      } );
      return out;
    }

    @Override public Optional<List<LegacySamples.Schedule>> schedules() {
      return scheduler ? Optional.of( schedules ) : Optional.empty();
    }

    @Override public Map<String, Integer> owned( Collection<String> us, Set<String> except ) {
      Map<String, Integer> out = new HashMap<>();
      owners.forEach( ( file, owner ) -> {
        if ( us.contains( owner ) && !except.contains( file ) ) {
          out.merge( owner, 1, Integer::sum );
        }
      } );
      return out;
    }

    @Override public boolean catalog( String name ) {
      return catalogs.contains( name );
    }

    @Override public List<String> modelsUsing( String c, Collection<String> exceptCatalogs, Collection<String> exceptDomains ) {
      return otherModelsOnConnection;
    }

    @Override public boolean domain( String id ) {
      return domains.contains( id );
    }

    @Override public boolean connection( String name ) {
      return connection;
    }

    @Override public List<String> referrers( String c ) {
      return referrers;
    }

    @Override public List<String> databaseFiles( String database ) {
      return dbFiles;
    }

    @Override public boolean user( String name ) {
      return users.containsKey( name );
    }

    @Override public Optional<Boolean> shippedPassword( String name ) {
      return users.get( name );
    }

    @Override public void deleteFile( String path ) {
      done.add( "file " + path );
    }

    @Override public void deleteFolder( String path ) {
      done.add( "folder " + path );
    }

    @Override public void deleteCatalog( String name ) {
      done.add( "catalog " + name );
    }

    @Override public void deleteDomain( String id ) {
      done.add( "domain " + id );
    }

    @Override public void deleteConnection( String name ) {
      if ( connectionRefuses != null ) {
        throw connectionRefuses;
      }
      done.add( "connection " + name );
    }

    @Override public void retireDatabase( String database ) {
      done.add( "database " + database );
    }

    @Override public void deleteUser( String name ) {
      done.add( "user " + name );
    }

    @Override public void audit( String line ) {
      audit.add( line );
    }
  }

  Fake env;

  @Before
  public void setUp() {
    // an updated server with the old samples as shipped, the CDF/CDE/CDA samples beside them
    env = new Fake().folder( SW ).folder( REPORTS ).folder( SW + "/Data Integration" ).folder( SW + "/Dashboards" )
      .file( SALES, "ab" ).file( INVOICE, "bb" ).file( KTR, null ).file( DASHBOARD, "dd" );
  }

  private Map<String, LegacySamples.Item> plan() {
    return new LegacySamples( env, MANIFEST ).preview().items().stream()
      .collect( Collectors.toMap( i -> i.kind() + " " + i.name(), i -> i, ( a, b ) -> a, LinkedHashMap::new ) );
  }

  private LegacySamples.Item item( String key ) {
    LegacySamples.Item i = plan().get( key );
    assertTrue( "no " + key + " in " + plan().keySet(), i != null );
    return i;
  }

  @Test
  public void aFileAsShippedGoes_inAnyShippedVersion() {
    assertTrue( item( "file " + SALES ).remove() ); // "ab", the older of its two shipped versions
    assertTrue( item( "file " + INVOICE ).remove() );
  }

  @Test
  public void aChangedFileStays() {
    env.sha.put( INVOICE, "changed" );
    LegacySamples.Item i = item( "file " + INVOICE );
    assertFalse( i.remove() );
    assertEquals( LegacySamples.CHANGED, i.reason() );
    assertFalse( "its folder isn't empty then", item( "folder " + REPORTS ).remove() );
  }

  @Test
  public void aTransformationGoesOnlyIfNeverSavedSinceImport() {
    assertTrue( item( "file " + KTR ).remove() );
    // the importer writes it twice, a moment apart
    env.entries.put( KTR, new LegacySamples.Entry( KTR, false, "admin", 1_000, 1_001 ) );
    assertTrue( item( "file " + KTR ).remove() );
    env.entries.put( KTR, new LegacySamples.Entry( KTR, false, "admin", 1_000, 1_000 + 60_000 ) );
    LegacySamples.Item i = item( "file " + KTR );
    assertFalse( i.remove() );
    assertEquals( LegacySamples.SAVED, i.reason() );
  }

  @Test
  public void anAddedFileKeepsItsFolder() {
    env.file( REPORTS + "/My report.prpt", "mine" );
    assertFalse( item( "folder " + REPORTS ).remove() );
    assertFalse( "an added file isn't listed, so never removed", plan().containsKey( "file " + REPORTS + "/My report.prpt" ) );
  }

  @Test
  public void foldersGoWhenEmptyButTheKeptSamplesKeepTheirParent() {
    assertTrue( item( "folder " + REPORTS ).remove() );
    assertTrue( item( "folder " + SW + "/Data Integration" ).remove() );
    LegacySamples.Item sw = item( "folder " + SW );
    assertFalse( "Dashboards (CDF/CDE/CDA) stays in it", sw.remove() );
    assertFalse( "the kept samples aren't even looked at", plan().keySet().stream().anyMatch( k -> k.contains( "/Dashboards" ) ) );
  }

  @Test
  public void aScheduledFileStays() {
    env.schedules.add( new LegacySamples.Schedule( SALES, "admin" ) );
    assertEquals( LegacySamples.SCHEDULED, item( "file " + SALES ).reason() );
    assertFalse( item( "file " + SALES ).remove() );
  }

  @Test
  public void withoutTheSchedulerNothingThatDependsOnItGoes() {
    env.scheduler = false;
    env.users.put( "suzy", Optional.of( true ) );
    assertFalse( item( "file " + SALES ).remove() );
    assertFalse( item( "user suzy" ).remove() );
  }

  @Test
  public void theModelsAndConnectionGoWhenOnlyTheOldSamplesUseThem() {
    env.names.put( SALES, Set.of( "SampleData", "SteelWheels" ) ); // goes with them
    Map<String, LegacySamples.Item> p = plan();
    assertTrue( p.get( "catalog SteelWheels" ).remove() );
    assertTrue( p.get( "catalog SampleData" ).remove() );
    assertTrue( p.get( "domain steel-wheels.xmi" ).remove() );
    assertTrue( p.get( "connection SampleData" ).remove() );
    assertTrue( p.get( "database sampledata" ).remove() );
  }

  @Test
  public void aFileThatStaysKeepsTheConnectionAndItsDatabase() {
    env.names.put( DASHBOARD, Set.of( "SampleData" ) ); // the kept CDA sample
    Map<String, LegacySamples.Item> p = plan();
    LegacySamples.Item c = p.get( "connection SampleData" );
    assertFalse( c.remove() );
    assertTrue( c.reason(), c.reason().contains( DASHBOARD ) );
    assertFalse( p.get( "database sampledata" ).remove() );
  }

  @Test
  public void anotherModelOnTheConnectionKeepsIt() {
    env.otherModelsOnConnection.add( "catalog My Sales" );
    LegacySamples.Item c = item( "connection SampleData" );
    assertFalse( c.remove() );
    assertTrue( c.reason(), c.reason().contains( "catalog My Sales" ) );
  }

  @Test
  public void aCatalogThatStaysKeepsTheConnection() {
    env.names.put( "/home/pat/Sales by line.xanalyzer", Set.of( "SteelWheels" ) );
    Map<String, LegacySamples.Item> p = plan();
    assertFalse( p.get( "catalog SteelWheels" ).remove() );
    assertFalse( p.get( "connection SampleData" ).remove() );
    assertTrue( p.get( "connection SampleData" ).reason().contains( "catalog SteelWheels" ) );
  }

  @Test
  public void aTransformationThatRefersToTheConnectionKeepsIt_unlessItGoesToo() {
    env.referrers.add( KTR ); // a shipped one, which goes
    assertTrue( item( "connection SampleData" ).remove() );
    env.referrers.add( "/home/pat/Load orders.ktr" );
    LegacySamples.Item c = item( "connection SampleData" );
    assertFalse( c.remove() );
    assertTrue( c.reason(), c.reason().contains( "/home/pat/Load orders.ktr" ) );
    assertFalse( item( "database sampledata" ).remove() );
  }

  @Test
  public void aConnectionThatCantBeRemovedKeepsItsDatabase_andTheRestGoesOn() {
    env.users.put( "suzy", Optional.of( true ) );
    env.connectionRefuses = new IllegalStateException( "referential integrity error" );
    LegacySamples.Report r = new LegacySamples( env, MANIFEST ).remove( false );
    Map<String, LegacySamples.Item> out = r.items().stream().collect( Collectors.toMap( i -> i.kind() + " " + i.name(), i -> i ) );
    assertFalse( out.get( "connection SampleData" ).remove() );
    assertTrue( out.get( "connection SampleData" ).reason().contains( "referential integrity" ) );
    assertFalse( out.get( "database sampledata" ).remove() );
    assertFalse( env.done.contains( "database sampledata" ) );
    assertTrue( "the users still go", env.done.contains( "user suzy" ) );
  }

  @Test
  public void theDatabaseIsRetiredWhenTheConnectionIsGoneAlready() {
    env.connection = false;
    assertTrue( item( "database sampledata" ).remove() );
    env.dbFiles = List.of();
    assertFalse( "nothing to do without files", plan().containsKey( "database sampledata" ) );
  }

  @Test
  public void aUserGoesOnlyWithNothingOwnedNoScheduleAndTheShippedPassword() {
    env.users.put( "suzy", Optional.of( true ) );
    env.users.put( "pat", Optional.of( false ) );
    assertTrue( item( "user suzy" ).remove() );
    assertEquals( LegacySamples.PASSWORD_CHANGED, item( "user pat" ).reason() );
    assertFalse( item( "user pat" ).remove() );
  }

  @Test
  public void aUserWhoOwnsAFileStays() {
    env.users.put( "suzy", Optional.of( true ) );
    env.owners.put( "/home/suzy/Notes.prpt", "suzy" );
    assertEquals( "owns 1 file: stays", item( "user suzy" ).reason() );
    // a file of the old samples she owns goes with them, and doesn't keep her
    env.owners.clear();
    env.owners.put( SALES, "suzy" );
    assertTrue( item( "user suzy" ).remove() );
  }

  @Test
  public void aUserWithASchedule_orAPasswordThatCantBeChecked_stays() {
    env.users.put( "suzy", Optional.of( true ) );
    env.schedules.add( new LegacySamples.Schedule( "/home/suzy/x.prpt", "suzy" ) );
    assertEquals( "has 1 schedule: stays", item( "user suzy" ).reason() );
    env.schedules.clear();
    env.users.put( "suzy", Optional.empty() );
    assertEquals( LegacySamples.PASSWORD_UNKNOWN, item( "user suzy" ).reason() );
  }

  @Test
  public void aDryRunRemovesNothing() {
    env.users.put( "suzy", Optional.of( true ) );
    LegacySamples.Report r = new LegacySamples( env, MANIFEST ).remove( true );
    assertTrue( r.dryRun() );
    assertFalse( r.applied() );
    assertTrue( env.done.isEmpty() );
    assertTrue( env.audit.isEmpty() );
  }

  @Test
  public void removalGoesFilesFirstThenFoldersModelsConnectionDatabaseUsers_andAuditsEach() {
    env.users.put( "suzy", Optional.of( true ) );
    LegacySamples.Report r = new LegacySamples( env, MANIFEST ).remove( false );
    assertTrue( r.applied() );
    assertEquals( Set.of( "file " + SALES, "file " + INVOICE, "file " + KTR, "folder " + REPORTS,
      "folder " + SW + "/Data Integration", "catalog SteelWheels", "catalog SampleData", "domain steel-wheels.xmi",
      "connection SampleData", "database sampledata", "user suzy" ), Set.copyOf( env.done ) );
    assertEquals( List.of( "file", "folder", "catalog", "domain", "connection", "database", "user" ), kinds( env.done ) );
    assertEquals( env.done.size(), env.audit.size() );
    assertTrue( env.audit.stream().noneMatch( a -> a.toLowerCase().contains( "password" ) ) );
  }

  @Test
  public void nothingLeftMeansNothingToShow() {
    env = new Fake();
    env.connection = false;
    env.catalogs.clear();
    env.domains.clear();
    env.dbFiles = List.of();
    assertFalse( new LegacySamples( env, MANIFEST ).preview().anything() );
  }

  @Test
  public void theShippedManifestListsTheOldSamplesButNotTheKeptOnes() {
    LegacySamples.Manifest m = LegacySamples.Manifest.shipped();
    assertTrue( m.files().containsKey( "/public/Steel Wheels/Reports/Product Sales.prpt" ) );
    assertTrue( m.files().keySet().stream().noneMatch( p -> p.contains( "/Dashboards/" ) || p.endsWith( ".locale" ) ) );
    assertTrue( m.files().values().stream().allMatch( h -> !h.isEmpty() && h.stream().allMatch( s -> s.matches( "[0-9a-f]{64}" ) ) ) );
    assertEquals( "SampleData", m.connection() );
    assertEquals( List.of( "/public/Steel Wheels/Dashboards" ), m.keep() );
  }

  /** The kinds in the order they were removed, each once. */
  private static List<String> kinds( List<String> done ) {
    return done.stream().map( d -> d.substring( 0, d.indexOf( ' ' ) ) ).distinct().toList();
  }

  // ------------------------------------------------------------------------------------------------ CWBA-1124

  static final String RETAIL = "/public/Retail";
  static final String TOP = RETAIL + "/Reports/Top Products.prpt";
  static final String SCORE = RETAIL + "/Reports/Store Scorecard.prpt";
  static final LegacySamples.BusinessSet RETAIL_SET = new LegacySamples.BusinessSet( "samples-retail", "Retail",
    new LegacySamples.Manifest( new LinkedHashMap<>( Map.of( TOP, List.of( "t2", "t1" ), SCORE, List.of( "s1" ) ) ),
      List.of( RETAIL + "/Reports", RETAIL ), List.of(), List.of( "Retail" ), List.of( "retail.xmi" ), "Retail", List.of(), "" ) );
  static final LegacySamples.BusinessSet SAAS_SET = new LegacySamples.BusinessSet( "samples-flowboard-saas", "Flowboard SaaS",
    new LegacySamples.Manifest( new LinkedHashMap<>(), List.of(), List.of(), List.of(), List.of(), "SaaS", List.of(), "" ) );

  private Fake businessServer() {
    Fake f = new Fake().folder( RETAIL ).folder( RETAIL + "/Reports" ).file( TOP, "t1" ).file( SCORE, "s1" );
    f.catalogs.clear();
    f.catalogs.add( "Retail" );
    f.domains.clear();
    f.domains.add( "retail.xmi" );
    return f;
  }

  @Test
  public void theBusinessSamplesGoAsShippedWithoutTheirDatabase() {
    Fake f = businessServer();
    LegacySamples.Report r = LegacySamples.businessSamples( f, List.of( RETAIL_SET ), id -> false, true, false );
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
    Fake f = businessServer();
    f.sha.put( TOP, "edited" );
    f.names.put( TOP, Set.of( "Retail" ) );
    LegacySamples.businessSamples( f, List.of( RETAIL_SET ), id -> false, true, false );
    assertFalse( f.done.contains( "file " + TOP ) );
    assertTrue( f.done.contains( "file " + SCORE ) );
    assertFalse( f.done.contains( "folder " + RETAIL + "/Reports" ) );
    assertFalse( f.done.contains( "catalog Retail" ) );
  }

  @Test
  public void aBusinessWhosePackageIsInstalledIsLeftToThePackage() {
    Fake f = businessServer();
    LegacySamples.Report r = LegacySamples.businessSamples( f, List.of( RETAIL_SET, SAAS_SET ),
      id -> id.equals( "samples-retail" ), true, false );
    assertTrue( f.done.stream().noneMatch( d -> d.contains( "Retail" ) ) );
    assertTrue( r.items().stream().anyMatch( i -> i.kind().equals( "package" ) && i.name().equals( "samples-retail" )
      && !i.remove() && i.reason().equals( LegacySamples.PACKAGE_INSTALLED ) ) );
  }

  @Test
  public void theBusinessPreviewAndADryRunRemoveNothing() {
    Fake f = businessServer();
    LegacySamples.Report preview = LegacySamples.businessSamples( f, List.of( RETAIL_SET ), id -> false, false, false );
    LegacySamples.Report dry = LegacySamples.businessSamples( f, List.of( RETAIL_SET ), id -> false, true, true );
    assertTrue( preview.dryRun() );
    assertTrue( dry.dryRun() );
    assertEquals( preview.items(), dry.items() );
    assertTrue( f.done.isEmpty() );
  }

  @Test
  public void theShippedBusinessManifestHasTheThreeBusinesses() {
    List<LegacySamples.BusinessSet> sets = LegacySamples.BusinessSet.shipped();
    assertEquals( List.of( "samples-flowboard-saas", "samples-meridian-health", "samples-retail" ),
      sets.stream().map( LegacySamples.BusinessSet::packageId ).toList() );
    for ( LegacySamples.BusinessSet s : sets ) {
      assertEquals( s.packageId(), "", s.manifest().database() );
      assertTrue( s.packageId(), s.manifest().users().isEmpty() );
      assertFalse( s.packageId(), s.manifest().files().isEmpty() );
      assertTrue( s.packageId(), s.manifest().domains().stream().allMatch( d -> d.endsWith( ".xmi" ) ) );
      // the business folder goes last, after the folders in it
      String last = s.manifest().folders().get( s.manifest().folders().size() - 1 );
      assertTrue( s.packageId(), s.manifest().folders().stream().allMatch( x -> x.equals( last ) || x.startsWith( last + "/" ) ) );
    }
  }
}
