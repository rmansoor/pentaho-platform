/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

import com.crosswalkdata.license.Activation;
import com.crosswalkdata.license.EntitlementGrant;
import com.crosswalkdata.license.EntitlementId;
import com.crosswalkdata.license.InstanceLimit;
import com.crosswalkdata.license.LicenseEnforcement;
import com.crosswalkdata.license.LicensePayload;
import com.crosswalkdata.license.LicenseState;
import com.crosswalkdata.license.LicenseStore;
import com.crosswalkdata.license.LicenseVerifier;
import com.crosswalkdata.license.TrustedKeys;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * CWBA-576: one license answer per license id, with the real license library: a v4 license with the Helix core and a
 * plugin grant, signed with a key pair made for the test and trusted through configuration, as the server trusts its
 * own key file.
 */
public class HelixLicensesTest {

  private static final long DAY = 24L * 60 * 60 * 1000;
  private static final String REPORTS = "helix.studio-reporting";
  private static final String[] PROPERTIES = { LicenseStore.FILE_PROPERTY, LicenseVerifier.PUBLIC_KEY_FILE_PROPERTY,
    LicenseEnforcement.LICENSE_KEY_SYSTEM_PROPERTY, LicenseEnforcement.SERVER_SAFE_PROPERTY, "KETTLE_HOME" };

  @Rule
  public TemporaryFolder temp = new TemporaryFolder();

  private final String[] saved = new String[ PROPERTIES.length ];
  private Path system;
  private KeyPair keys;

  @Before
  public void isolate() throws Exception {
    for ( int i = 0; i < PROPERTIES.length; i++ ) {
      saved[ i ] = System.getProperty( PROPERTIES[ i ] );
      System.clearProperty( PROPERTIES[ i ] );
    }
    System.setProperty( "KETTLE_HOME", temp.newFolder( "home" ).getAbsolutePath() );
    system = temp.newFolder( "pentaho-solutions", "system" ).toPath();
    Files.createDirectories( system.resolve( HelixLicense.FOLDER ) );
    KeyPairGenerator generator = KeyPairGenerator.getInstance( "EC" );
    generator.initialize( 256 );
    keys = generator.generateKeyPair();
    Files.write( system.resolve( HelixLicense.FOLDER ).resolve( HelixLicense.PUBLIC_KEY_FILE_NAME ),
      keys.getPublic().getEncoded() );
    HelixLicense.configure( system );
  }

  @After
  public void restore() {
    for ( int i = 0; i < PROPERTIES.length; i++ ) {
      if ( saved[ i ] == null ) {
        System.clearProperty( PROPERTIES[ i ] );
      } else {
        System.setProperty( PROPERTIES[ i ], saved[ i ] );
      }
    }
    LicenseEnforcement.setServerSafe( false );
    HelixLicense.reset();
    HelixLicenses.reset();
  }

  /** A license with the Helix core and, when {@code reportsEnd} isn't 0, a Studio Reporting grant ending then. */
  private void install( long coreEnd, long reportsEnd, int revision ) throws Exception {
    long start = System.currentTimeMillis() - DAY;
    EntitlementGrant core = new EntitlementGrant( EntitlementId.HELIX_CORE, start, coreEnd );
    LicensePayload payload = LicensePayload.withEntitlements( UUID.fromString( "7e570000-0000-4000-8000-000000000001" ),
      "Acme Corp", "ee", start, coreEnd, InstanceLimit.NONE, false, UUID.fromString(
        "7e570000-0000-4000-8000-000000000901" ), revision,
      reportsEnd == 0 ? Arrays.asList( core )
        : Arrays.asList( core, new EntitlementGrant( EntitlementId.of( REPORTS ), start, reportsEnd ) ) )
      .withKeyId( TrustedKeys.idOf( keys.getPublic() ) );
    LicenseStore.write( Activation.sign( payload, UUID.randomUUID(), start, null, keys.getPrivate() ).encode() );
  }

  private static String day( long millis ) {
    return java.time.Instant.ofEpochMilli( millis ).atZone( java.time.ZoneOffset.UTC ).toLocalDate().toString();
  }

  /** CWBA-1278: a license with the Helix core ending {@code coreEnd} and the given grants. */
  private int revision;

  private void installGrants( long coreEnd, EntitlementGrant... more ) throws Exception {
    long start = System.currentTimeMillis() - 60 * DAY; // before every grant the tests give (a grant can't start earlier)
    java.util.List<EntitlementGrant> grants = new java.util.ArrayList<>();
    grants.add( new EntitlementGrant( EntitlementId.HELIX_CORE, start, coreEnd ) );
    grants.addAll( Arrays.asList( more ) );
    LicensePayload payload = LicensePayload.withEntitlements( UUID.fromString( "7e570000-0000-4000-8000-000000000002" ),
      "Acme Corp", "ee", start, coreEnd, InstanceLimit.NONE, false, UUID.fromString(
        "7e570000-0000-4000-8000-000000000902" ), ++revision, grants ).withKeyId( TrustedKeys.idOf( keys.getPublic() ) );
    LicenseStore.write( Activation.sign( payload, UUID.randomUUID(), start, null, keys.getPrivate() ).encode() );
    HelixLicense.get().reload();
  }

  // --- the answers -------------------------------------------------------------------------------------------------

  @Test
  public void aGrantedPluginIsLicensedWithItsEnd() throws Exception {
    long end = System.currentTimeMillis() + 200 * DAY;
    install( System.currentTimeMillis() + 365 * DAY, end, 1 );
    Map<String, Object> a = HelixLicenses.get().apply( REPORTS );
    assertEquals( REPORTS, a.get( "licenseId" ) );
    assertEquals( "LICENSED", a.get( "state" ) );
    assertEquals( true, a.get( "usable" ) );
    assertEquals( day( end ), a.get( "endsAt" ) );
    assertEquals( "the Helix core too", "LICENSED", HelixLicenses.get().apply( "helix.core" ).get( "state" ) );
  }

  @Test
  public void aPluginTheLicenseDoesNotGrantIsNotLicensed() throws Exception {
    install( System.currentTimeMillis() + 365 * DAY, 0, 1 );
    Map<String, Object> a = HelixLicenses.get().apply( REPORTS );
    assertEquals( "NOT_LICENSED", a.get( "state" ) );
    assertEquals( false, a.get( "usable" ) );
    assertNull( a.get( "endsAt" ) );
    assertFalse( "says why", ( (String) a.get( "reason" ) ).isEmpty() );
  }

  @Test
  public void withoutAnyLicenseEveryPluginIsNotLicensed() {
    Map<String, Object> a = HelixLicenses.get().apply( REPORTS );
    assertEquals( "NOT_LICENSED", a.get( "state" ) );
    assertEquals( false, a.get( "usable" ) );
  }

  @Test
  public void aGrantEndingSoonIsEndingAndStillUsable() throws Exception {
    install( System.currentTimeMillis() + 365 * DAY, System.currentTimeMillis() + 10 * DAY, 1 );
    Map<String, Object> a = HelixLicenses.get().apply( REPORTS );
    assertEquals( "ENDING", a.get( "state" ) );
    assertEquals( true, a.get( "usable" ) );
    assertTrue( a.get( "reason" ).toString(), a.get( "reason" ).toString().contains( REPORTS ) );
  }

  @Test
  public void aPluginThatNeedsNoLicenseIsNotRequired() {
    for ( String none : new String[] { "none", "", null } ) {
      Map<String, Object> a = HelixLicenses.get().apply( none );
      assertEquals( HelixLicenses.NOT_REQUIRED, a.get( "state" ) );
      assertEquals( true, a.get( "usable" ) );
      assertEquals( "none", a.get( "licenseId" ) );
    }
  }

  @Test
  public void somethingThatIsNotALicenseIdIsNotLicensedAndNeverThrows() {
    for ( String bad : new String[] { "Helix.Reports", "../etc", "nodot", "helix." + "x".repeat( 80 ) } ) {
      Map<String, Object> a = HelixLicenses.get().apply( bad );
      assertEquals( bad, "NOT_LICENSED", a.get( "state" ) );
      assertTrue( a.get( "reason" ).toString().contains( "not a license id" ) );
    }
  }

  @Test
  public void theAnswerHasOnlyJdkTypesAndTheSameKeysEveryTime() throws Exception {
    install( System.currentTimeMillis() + 365 * DAY, System.currentTimeMillis() + 100 * DAY, 1 );
    for ( String id : new String[] { REPORTS, "helix.other", "none", "bad id" } ) {
      Map<String, Object> a = HelixLicenses.get().apply( id );
      assertEquals( Arrays.asList( "licenseId", "state", "usable", "reason", "reasonCode", "endsAt" ),
        new java.util.ArrayList<>( a.keySet() ) );
      for ( Object v : a.values() ) {
        assertTrue( v == null || v instanceof String || v instanceof Boolean );
      }
    }
    assertTrue( "a Function, as plugins look it up", HelixLicenses.get() instanceof Function );
  }

  // --- cached, and seen without a restart --------------------------------------------------------------------------

  @Test
  public void answersAreCachedAndForgottenWhenTheLicenseIsReadAgain() throws Exception {
    AtomicLong now = new AtomicLong( 1_000_000 );
    HelixLicense license = new HelixLicense( LicenseEnforcement::status, now::get );
    AtomicInteger asked = new AtomicInteger();
    HelixLicenses licenses = new HelixLicenses( license, id -> {
      asked.incrementAndGet();
      return LicenseEnforcement.state( id );
    } );

    Map<String, Object> first = licenses.apply( REPORTS );
    assertEquals( "NOT_LICENSED", first.get( "state" ) );
    assertEquals( "cached (the sentence is made per call; the state isn't asked again)", first, licenses.apply( REPORTS ) );
    assertEquals( 1, asked.get() );

    // a license installed (by the console or the command line): seen at the next check, no restart
    install( System.currentTimeMillis() + 365 * DAY, System.currentTimeMillis() + 200 * DAY, 1 );
    Path file = system.resolve( HelixLicense.FOLDER ).resolve( HelixLicense.FILE_NAME );
    Files.setLastModifiedTime( file, FileTime.fromMillis( System.currentTimeMillis() + 2000 ) );
    now.addAndGet( HelixLicense.CHECK_INTERVAL_MILLIS + 1 );
    assertEquals( "LICENSED", licenses.apply( REPORTS ).get( "state" ) );
    assertEquals( 2, asked.get() );

    // reload() after an install from the console: forgotten at once
    license.reload();
    licenses.apply( REPORTS );
    assertEquals( 3, asked.get() );
  }

  @Test
  public void aFailedCheckIsAnAnswerNotAnErrorAndIsNotKept() {
    AtomicInteger calls = new AtomicInteger();
    HelixLicenses licenses = new HelixLicenses( HelixLicense.get(), id -> {
      if ( calls.incrementAndGet() == 1 ) {
        throw new IllegalStateException( "boom" );
      }
      return LicenseEnforcement.state( id );
    } );
    Map<String, Object> a = licenses.apply( REPORTS );
    assertEquals( LicenseState.Kind.NOT_LICENSED.name(), a.get( "state" ) );
    assertTrue( a.get( "reason" ).toString().contains( "boom" ) );
    licenses.apply( REPORTS );
    assertEquals( "asked again, not served the failure from the cache", 2, calls.get() );
  }

  // --- CWBA-1278: a sentence and a code, not the library's text --------------------------------------------------------

  private static String english( long millis ) {
    return java.time.format.DateTimeFormatter.ofLocalizedDate( java.time.format.FormatStyle.LONG )
      .withLocale( java.util.Locale.ENGLISH ).format( java.time.Instant.ofEpochMilli( millis )
        .atZone( java.time.ZoneOffset.UTC ).toLocalDate() );
  }

  private static Map<String, Object> ask( String id ) {
    return HelixLicenses.get().answer( id, "Studio Reporting", java.util.Locale.ENGLISH );
  }

  @Test
  public void eachReasonIsASentenceWithAStableCode() throws Exception {
    long now = System.currentTimeMillis();
    Map<String, Object> a = ask( REPORTS );
    assertEquals( "NO_LICENSE", a.get( "reasonCode" ) );
    assertEquals( "No license is installed.", a.get( "reason" ) );

    installGrants( now + 365 * DAY );
    a = ask( REPORTS );
    assertEquals( "NOT_INCLUDED", a.get( "reasonCode" ) );
    assertEquals( "This license doesn't include Studio Reporting.", a.get( "reason" ) );

    long later = now + 20 * DAY;
    installGrants( now + 365 * DAY, new EntitlementGrant( EntitlementId.of( REPORTS ), later, 0 ) );
    a = ask( REPORTS );
    assertEquals( "NOT_YET_ACTIVE", a.get( "reasonCode" ) );
    assertEquals( "Studio Reporting is licensed from " + english( later ) + ".", a.get( "reason" ) );

    long soon = now + 10 * DAY;
    installGrants( now + 365 * DAY, new EntitlementGrant( EntitlementId.of( REPORTS ), now - 30 * DAY, soon ) );
    a = ask( REPORTS );
    assertEquals( "ENDING", a.get( "reasonCode" ) );
    assertEquals( "Studio Reporting's license ends on " + english( soon ) + ".", a.get( "reason" ) );

    long ended = now - 2 * DAY;
    installGrants( now + 365 * DAY, new EntitlementGrant( EntitlementId.of( REPORTS ), now - 30 * DAY, ended ) );
    a = ask( REPORTS );
    assertEquals( "ENDED", a.get( "reasonCode" ) );
    assertEquals( "Studio Reporting's license ended on " + english( ended ) + ".", a.get( "reason" ) );

    // the license itself ended two days ago: a grant running then is in the grace period
    installGrants( ended, new EntitlementGrant( EntitlementId.of( REPORTS ), now - 30 * DAY, 0 ) );
    a = ask( REPORTS );
    assertEquals( a.toString(), "GRACE", a.get( "reasonCode" ) );
    assertTrue( a.get( "reason" ).toString(), a.get( "reason" ).toString().startsWith(
      "Studio Reporting's license has ended; its grace period lasts until " ) );

    installGrants( now + 365 * DAY, new EntitlementGrant( EntitlementId.of( REPORTS ), now - 30 * DAY, 0 ) );
    a = ask( REPORTS );
    assertEquals( "LICENSED", a.get( "state" ) );
    assertEquals( "", a.get( "reasonCode" ) );
    assertEquals( "", a.get( "reason" ) );
  }

  @Test
  public void theSentenceIsInTheCallersLanguageAndEnglishOtherwise() throws Exception {
    installGrants( System.currentTimeMillis() + 365 * DAY );
    assertEquals( "Diese Lizenz umfasst Studio Reporting nicht.",
      HelixLicenses.get().answer( REPORTS, "Studio Reporting", java.util.Locale.GERMAN ).get( "reason" ) );
    assertEquals( "Cette licence n'inclut pas Studio Reporting.",
      HelixLicenses.get().answer( REPORTS, "Studio Reporting", java.util.Locale.FRENCH ).get( "reason" ) );
    assertEquals( "此许可证不包含 Studio Reporting。",
      HelixLicenses.get().answer( REPORTS, "Studio Reporting", java.util.Locale.SIMPLIFIED_CHINESE ).get( "reason" ) );
    assertEquals( "a language Helix doesn't have", "This license doesn't include Studio Reporting.",
      HelixLicenses.get().answer( REPORTS, "Studio Reporting", java.util.Locale.JAPANESE ).get( "reason" ) );
    assertEquals( "without a name, the license id", "This license doesn't include " + REPORTS + ".",
      HelixLicenses.get().answer( REPORTS, null, java.util.Locale.ENGLISH ).get( "reason" ) );
    assertEquals( "the code doesn't change with the language", "NOT_INCLUDED",
      HelixLicenses.get().answer( REPORTS, "Studio Reporting", java.util.Locale.GERMAN ).get( "reasonCode" ) );
  }

  @Test
  public void everyCodeHasASentenceInEveryLanguage() throws Exception {
    String[] codes = { "NO_LICENSE", "NOT_ACTIVATED", "WRONG_MACHINE", "INVALID_LICENSE", "CLOCK_BACK", "NOT_INCLUDED",
      "NOT_YET_ACTIVE", "ENDED", "ENDING", "GRACE", "TRIAL", "NOT_A_LICENSE_ID", "CHECK_FAILED" };
    for ( String language : new String[] { "", "_de", "_es", "_fr", "_zh_CN" } ) {
      java.util.Properties p = new java.util.Properties();
      try ( java.io.Reader r = new java.io.InputStreamReader( HelixLicenses.class.getResourceAsStream(
        "reasons" + language + ".properties" ), java.nio.charset.StandardCharsets.UTF_8 ) ) {
        p.load( r );
      }
      assertEquals( language, new java.util.TreeSet<>( Arrays.asList( codes ) ), new java.util.TreeSet<>( p.stringPropertyNames() ) );
      for ( String code : codes ) {
        String s = HelixLicenses.sentence( code, "X", System.currentTimeMillis(), language.isEmpty() ? java.util.Locale.ENGLISH
          : java.util.Locale.forLanguageTag( language.substring( 1 ).replace( '_', '-' ) ), "detail" );
        assertFalse( language + " " + code + ": " + s, s.contains( "{" ) || s.isBlank() );
      }
    }
  }

  @Test
  public void anInstalledLicenseThatCantBeReadIsNotCalledMissing() throws Exception {
    installGrants( System.currentTimeMillis() + 365 * DAY );
    // the same license again at an older revision: the reader refuses it, but a license is installed
    revision = 0;
    installGrants( System.currentTimeMillis() + 365 * DAY );
    Map<String, Object> a = ask( REPORTS );
    assertEquals( a.toString(), "INVALID_LICENSE", a.get( "reasonCode" ) );
    assertEquals( "The installed license can't be read or isn't genuine.", a.get( "reason" ) );
  }
}
