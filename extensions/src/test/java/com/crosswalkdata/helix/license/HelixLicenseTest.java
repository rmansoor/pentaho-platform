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
import com.crosswalkdata.license.LicenseStatus;
import com.crosswalkdata.license.LicenseStore;
import com.crosswalkdata.license.LicenseVerifier;
import com.crosswalkdata.license.TrustedKeys;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * CWBA-574: Helix reads its license with the real library, in server-safe mode, from the server's own folder, and
 * shows it. The licenses here are signed with a key pair made for the test; the server trusts it through
 * {@code crosswalk.license.publicKeyFile}, as the server does with its own key file.
 */
public class HelixLicenseTest {

  private static final long DAY = 24L * 60 * 60 * 1000;
  private static final EntitlementId PLUGIN = EntitlementId.of( "helix.reports" );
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
  }

  private String activation( long start, long end ) throws Exception {
    LicensePayload payload = LicensePayload.withEntitlements( UUID.randomUUID(), "Acme Corp", "ee", start, end,
      InstanceLimit.NONE, false, UUID.randomUUID(), 3, Arrays.asList(
        new EntitlementGrant( EntitlementId.HELIX_CORE, start, end ),
        new EntitlementGrant( PLUGIN, start, start + 100 * DAY, 10, "users" ) ) )
      .withKeyId( TrustedKeys.idOf( keys.getPublic() ) );
    return Activation.sign( payload, UUID.randomUUID(), start, null, keys.getPrivate() ).encode();
  }

  private Path licenseFile() {
    return system.resolve( HelixLicense.FOLDER ).resolve( HelixLicense.FILE_NAME );
  }

  // --- configuration -----------------------------------------------------------------------------------------------

  @Test
  public void configureUsesTheServerFolderAndServerSafeMode() {
    HelixLicense.configure( system );
    assertTrue( LicenseEnforcement.isServerSafe() );
    assertEquals( licenseFile().toAbsolutePath(), LicenseStore.getLicenseFilePath().toAbsolutePath() );
    assertEquals( system.resolve( HelixLicense.FOLDER ).resolve( HelixLicense.PUBLIC_KEY_FILE_NAME ).toAbsolutePath()
      .toString(), System.getProperty( LicenseVerifier.PUBLIC_KEY_FILE_PROPERTY ) );
    assertFalse( "never PDI's folder", LicenseStore.getLicenseFilePath().toString().contains( ".kettle" ) );
  }

  @Test
  public void configureMakesTheLibrarysMessagesNameHelix() {
    HelixLicense.configure( system );
    // nothing is installed here, so the result is "not installed"
    String advice = LicenseEnforcement.advice( HelixLicense.get().reload().getResult().orElseThrow() );
    assertEquals( "Activate Helix: use Administration > License in the console, or run 'helix-license.sh activate'"
      + " (helix-license.bat activate on Windows).", advice );
    assertFalse( advice, advice.contains( "PDI" ) || advice.contains( "Spoon" ) || advice.contains( "./license.sh" ) );
  }

  @Test
  public void configureKeepsWhatIsSetAlready() throws Exception {
    String file = temp.getRoot().toPath().resolve( "elsewhere.lic" ).toString();
    String key = temp.newFile( "other.der" ).getAbsolutePath();
    System.setProperty( LicenseStore.FILE_PROPERTY, file );
    System.setProperty( LicenseVerifier.PUBLIC_KEY_FILE_PROPERTY, key );
    HelixLicense.configure( system );
    assertEquals( file, LicenseStore.getLicenseFilePath().toString() );
    assertEquals( key, System.getProperty( LicenseVerifier.PUBLIC_KEY_FILE_PROPERTY ) );
  }

  @Test
  public void withoutAKeyFileNoKeyIsConfigured() throws Exception {
    Files.delete( system.resolve( HelixLicense.FOLDER ).resolve( HelixLicense.PUBLIC_KEY_FILE_NAME ) );
    HelixLicense.configure( system );
    assertNull( System.getProperty( LicenseVerifier.PUBLIC_KEY_FILE_PROPERTY ) );
  }

  // --- what is shown -----------------------------------------------------------------------------------------------

  @Test
  public void noLicense() throws Exception {
    HelixLicense.configure( system );
    LicenseStatus status = HelixLicense.get().reload();
    Map<String, Object> json = HelixLicense.toJson( status, 0 );
    assertEquals( "NOT_LICENSED", json.get( "state" ) );
    assertEquals( "NOT_INSTALLED", json.get( "status" ) );
    assertEquals( "none", json.get( "source" ) );
    assertNull( json.get( "license" ) );
    assertEquals( "1970-01-01T00:00:00Z", json.get( "checkedAt" ) );
    assertTrue( HelixLicense.logLine( status ), HelixLicense.logLine( status ).startsWith(
      "Helix license: NOT_LICENSED (No license is installed" ) );
  }

  @Test
  @SuppressWarnings( "unchecked" )
  public void aLicenseIsShownWithoutItsText() throws Exception {
    HelixLicense.configure( system );
    long start = System.currentTimeMillis() - DAY;
    long end = start + 365 * DAY;
    String code = activation( start, end );
    LicenseStore.write( code );
    LicenseStatus status = HelixLicense.get().reload();
    assertEquals( LicenseState.Kind.LICENSED, status.getState().getKind() );

    Map<String, Object> json = HelixLicense.toJson( status, System.currentTimeMillis() );
    assertEquals( "LICENSED", json.get( "state" ) );
    assertEquals( "VALID", json.get( "status" ) );
    assertEquals( "file", json.get( "source" ) );
    assertTrue( ( (List<?>) json.get( "warnings" ) ).isEmpty() );
    Map<String, Object> license = (Map<String, Object>) json.get( "license" );
    assertEquals( "Acme Corp", license.get( "customer" ) );
    assertEquals( java.time.Instant.ofEpochMilli( end ).atZone( java.time.ZoneOffset.UTC ).toLocalDate().toString(),
      license.get( "endsAt" ) );
    assertEquals( TrustedKeys.idOf( keys.getPublic() ), license.get( "keyId" ) );
    assertEquals( 3L, license.get( "revision" ) );
    List<Map<String, Object>> grants = (List<Map<String, Object>>) license.get( "grants" );
    assertEquals( 2, grants.size() );
    assertEquals( "helix.core", grants.get( 0 ).get( "id" ) );
    assertNull( grants.get( 0 ).get( "count" ) );
    assertEquals( "helix.reports", grants.get( 1 ).get( "id" ) );
    assertEquals( 10, grants.get( 1 ).get( "count" ) );
    assertEquals( "users", grants.get( 1 ).get( "unit" ) );
    assertEquals( true, grants.get( 1 ).get( "active" ) );

    String text = new ObjectMapper().writeValueAsString( json ) + HelixLicense.logLine( status );
    assertFalse( "no license text", text.contains( code.substring( 0, 40 ) ) );
    assertTrue( HelixLicense.logLine( status ), HelixLicense.logLine( status ).contains(
      "LICENSED, customer Acme Corp, ends " + license.get( "endsAt" ) + ", grants helix.core, helix.reports" ) );
  }

  @Test
  @SuppressWarnings( "unchecked" )
  public void aClockSetBackIsAWarningAndTheLicenseIsStillShown() throws Exception {
    HelixLicense.configure( system );
    long start = System.currentTimeMillis() - DAY;
    LicenseStore.write( activation( start, start + 365 * DAY ) );
    Path seen = licenseFile().resolveSibling( HelixLicense.FILE_NAME + ".seen" );
    Files.write( seen, Long.toString( System.currentTimeMillis() + 3 * DAY ).getBytes( StandardCharsets.US_ASCII ) );
    LicenseStatus status = HelixLicense.get().reload();
    Map<String, Object> json = HelixLicense.toJson( status, 0 );
    assertEquals( "CLOCK_ROLLBACK", json.get( "status" ) );
    List<Map<String, String>> warnings = (List<Map<String, String>>) json.get( "warnings" );
    assertEquals( "CLOCK_BACK", warnings.get( 0 ).get( "code" ) );
    assertEquals( "Acme Corp", ( (Map<String, Object>) json.get( "license" ) ).get( "customer" ) );
  }

  @Test
  @SuppressWarnings( "unchecked" )
  public void anEndingLicenseWarns() throws Exception {
    HelixLicense.configure( system );
    long start = System.currentTimeMillis() - 300 * DAY;
    LicenseStore.write( activation( start, System.currentTimeMillis() + 10 * DAY ) );
    Map<String, Object> json = HelixLicense.toJson( HelixLicense.get().reload(), 0 );
    assertEquals( "ENDING", json.get( "state" ) );
    assertEquals( "ENDING", ( (List<Map<String, String>>) json.get( "warnings" ) ).get( 0 ).get( "code" ) );
  }

  @Test
  public void aLicenseFromAnotherKeyIsNotLicensed() throws Exception {
    HelixLicense.configure( system );
    String code = activation( System.currentTimeMillis() - DAY, System.currentTimeMillis() + DAY * 365 );
    KeyPairGenerator generator = KeyPairGenerator.getInstance( "EC" );
    generator.initialize( 256 );
    Files.write( system.resolve( HelixLicense.FOLDER ).resolve( HelixLicense.PUBLIC_KEY_FILE_NAME ),
      generator.generateKeyPair().getPublic().getEncoded() );
    LicenseStore.write( code );
    LicenseStatus status = HelixLicense.get().reload();
    assertEquals( LicenseState.Kind.NOT_LICENSED, status.getState().getKind() );
    assertEquals( "INVALID_SIGNATURE", HelixLicense.toJson( status, 0 ).get( "status" ) );
  }

  // --- caching -----------------------------------------------------------------------------------------------------

  @Test
  public void theStateIsKeptUntilTheFileChangesOrItIsTooOld() throws Exception {
    HelixLicense.configure( system );
    AtomicInteger reads = new AtomicInteger();
    AtomicLong now = new AtomicLong( 1_000_000 );
    HelixLicense license = new HelixLicense( () -> {
      reads.incrementAndGet();
      return LicenseEnforcement.status();
    }, now::get );

    LicenseStatus first = license.status();
    assertEquals( 1, reads.get() );
    now.addAndGet( HelixLicense.CHECK_INTERVAL_MILLIS + 1 );
    assertSame( "nothing changed", first, license.status() );
    assertEquals( 1, reads.get() );

    // a CLI install while the server runs: seen at the next check
    long start = System.currentTimeMillis() - DAY;
    LicenseStore.write( activation( start, start + 365 * DAY ) );
    Files.setLastModifiedTime( licenseFile(), FileTime.fromMillis( System.currentTimeMillis() + 2000 ) );
    assertSame( "within the interval", first, license.status() );
    now.addAndGet( HelixLicense.CHECK_INTERVAL_MILLIS );
    assertEquals( LicenseState.Kind.LICENSED, license.status().getState().getKind() );
    assertEquals( 2, reads.get() );

    // too old: read again even if nothing changed
    now.addAndGet( HelixLicense.MAX_AGE_MILLIS );
    license.status();
    assertEquals( 3, reads.get() );

    // an install from the console: read at once
    license.reload();
    assertEquals( 4, reads.get() );
    assertEquals( now.get(), license.readAt() );
  }
}
