/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

import com.crosswalkdata.license.Activation;
import com.crosswalkdata.license.EntitlementGrant;
import com.crosswalkdata.license.EntitlementId;
import com.crosswalkdata.license.InstanceLimit;
import com.crosswalkdata.license.LicenseEnforcement;
import com.crosswalkdata.license.LicensePayload;
import com.crosswalkdata.license.LicenseStore;
import com.crosswalkdata.license.LicenseVerifier;
import com.crosswalkdata.license.TrustedKeys;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * CWBA-1368: the server trusts only the licence key it ships with, the production license public key embedded in its
 * crosswalk-license library; no file in {@code system/helix-license} and no setting changes it. The key is read from
 * the library jar on the class path (test JVMs read a test-only key first, from the boot class path); its checksum is
 * pinned so it can't change by accident.
 */
public class ShippedLicenseKeyTest {

  /** The public half of the production license key (X.509 DER), from {@code aws kms get-public-key}. */
  static final String PRODUCTION_KEY_SHA256 = "1d29ff2ad69b76631f36055228fa9bd24f78461e523b74a9340692ac5666cbc0";
  private static final long DAY = 24L * 60 * 60 * 1000;
  private static final String[] PROPERTIES = { LicenseStore.FILE_PROPERTY, "crosswalk.license.publicKeyFile",
    LicenseEnforcement.LICENSE_KEY_SYSTEM_PROPERTY, "helix.license.server-safe", "KETTLE_HOME" };

  @Rule
  public TemporaryFolder temp = new TemporaryFolder();

  private final String[] saved = new String[ PROPERTIES.length ];
  private Path system;

  /** The license folder in the package sources (the tests run in the extensions module's folder). */
  static Path packagedFolder() {
    File module = new File( System.getProperty( "basedir", "." ) ).getAbsoluteFile();
    Path p = module.getParentFile().toPath().resolve( "assemblies/pentaho-solutions/src/main/resources/"
      + "pentaho-solutions/system/helix-license" );
    assertTrue( "the package has " + p, Files.isDirectory( p ) );
    return p;
  }

  /** The key the license library jar embeds, as the jar carries it (not what the test boot class path holds). */
  static byte[] embedded() throws Exception {
    Path jar = Path.of( LicenseVerifier.class.getProtectionDomain().getCodeSource().getLocation().toURI() );
    try ( JarFile file = new JarFile( jar.toFile() ) ) {
      JarEntry entry = file.getJarEntry( "com/crosswalkdata/license/license-public-key.der" );
      assertNotNull( "the license library " + jar + " embeds its key", entry );
      try ( InputStream in = file.getInputStream( entry ) ) {
        return in.readAllBytes();
      }
    }
  }

  @Before
  public void isolate() throws Exception {
    for ( int i = 0; i < PROPERTIES.length; i++ ) {
      saved[ i ] = System.getProperty( PROPERTIES[ i ] );
      System.clearProperty( PROPERTIES[ i ] );
    }
    System.setProperty( "KETTLE_HOME", temp.newFolder( "home" ).getAbsolutePath() );
    system = temp.newFolder( "pentaho-solutions", "system" ).toPath();
    Files.createDirectories( system.resolve( HelixLicense.FOLDER ) );
    HelixLicense.configure( system );
    HelixLicenses.reset();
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

  private static KeyPair pair() throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance( "EC" );
    generator.initialize( 256 );
    return generator.generateKeyPair();
  }

  /** Installs a license with the Helix core and Studio Reporting, signed by {@code signer}. */
  private void install( KeyPair signer ) throws Exception {
    long start = System.currentTimeMillis() - DAY;
    long end = System.currentTimeMillis() + 365 * DAY;
    LicensePayload payload = LicensePayload.withEntitlements( UUID.randomUUID(), "Acme Corp", "helix", start, end,
      InstanceLimit.NONE, false, UUID.randomUUID(), 1, Arrays.asList(
        new EntitlementGrant( EntitlementId.HELIX_CORE, start, end ),
        new EntitlementGrant( EntitlementId.of( "helix.studio-reporting" ), start, end ) ) )
      .withKeyId( TrustedKeys.idOf( signer.getPublic() ) );
    LicenseStore.write( Activation.sign( payload, UUID.randomUUID(), start, null, signer.getPrivate() ).encode() );
    HelixLicense.get().reload();
  }

  @Test
  public void theLibraryEmbedsTheProductionKey() throws Exception {
    byte[] der = embedded();
    StringBuilder hex = new StringBuilder();
    for ( byte b : MessageDigest.getInstance( "SHA-256" ).digest( der ) ) {
      hex.append( String.format( "%02x", b ) );
    }
    assertEquals( PRODUCTION_KEY_SHA256, hex.toString() );
    java.security.PublicKey key = LicenseVerifier.publicKey( der );
    assertEquals( "EC", key.getAlgorithm() );
    assertEquals( "X.509", key.getFormat() );
    assertEquals( 91, der.length );
    assertNotEquals( "the test-only key is not the production key", TrustedKeys.idOf( key ),
      TrustedKeys.idOf( TestLicenseKeys.pair().getPublic() ) );
  }

  @Test
  public void thePackageShipsNoKeyFile() throws Exception {
    try ( java.util.stream.Stream<Path> files = Files.list( packagedFolder() ) ) {
      assertEquals( "key files in the package's license folder", Arrays.asList(),
        files.map( p -> p.getFileName().toString() ).filter( n -> n.endsWith( ".der" ) || n.endsWith( ".pem" ) )
          .collect( java.util.stream.Collectors.toList() ) );
    }
  }

  @Test
  public void aLicenseSignedByAnotherKeyIsNotAcceptedAndTheAnswerSaysSo() throws Exception {
    install( pair() );
    Map<String, Object> a = HelixLicenses.get().answer( "helix.studio-reporting", "Studio Reporting",
      java.util.Locale.ENGLISH );
    assertNotEquals( a.toString(), "LICENSED", a.get( "state" ) );
    assertEquals( false, a.get( "usable" ) );
    assertEquals( a.toString(), "INVALID_LICENSE", a.get( "reasonCode" ) );
    assertEquals( "The installed license can't be read or isn't genuine.", a.get( "reason" ) );
  }

  /** A key file in the license folder and the setting earlier versions read: neither makes another key trusted. */
  @Test
  public void neitherAKeyFileNorTheOldSettingMakesAnotherKeyTrusted() throws Exception {
    KeyPair mine = pair();
    Path inFolder = system.resolve( HelixLicense.FOLDER ).resolve( "license-public-key.der" );
    Files.write( inFolder, mine.getPublic().getEncoded() );
    Path mineFile = temp.newFile( "my-key.der" ).toPath();
    Files.write( mineFile, mine.getPublic().getEncoded() );
    System.setProperty( "crosswalk.license.publicKeyFile", mineFile.toString() );
    HelixLicense.reset();
    HelixLicense.configure( system );
    install( mine );
    Map<String, Object> a = HelixLicenses.get().answer( "helix.studio-reporting", "Studio Reporting",
      java.util.Locale.ENGLISH );
    assertNotEquals( a.toString(), "LICENSED", a.get( "state" ) );
    assertEquals( false, a.get( "usable" ) );
    assertEquals( a.toString(), "INVALID_LICENSE", a.get( "reasonCode" ) );
  }

  /** The test-only route works: a license the test-only key signed is genuine in this test JVM. */
  @Test
  public void inTestsTheTestOnlyKeyIsTrusted() throws Exception {
    install( TestLicenseKeys.pair() );
    Map<String, Object> a = HelixLicenses.get().answer( "helix.studio-reporting", "Studio Reporting",
      java.util.Locale.ENGLISH );
    assertEquals( a.toString() + " (the surefire argLine must put src/test/dev-key on the boot class path)", "LICENSED",
      a.get( "state" ) );
  }
}
