/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

import com.crosswalkdata.license.Activation;
import com.crosswalkdata.license.ActivationRequest;
import com.crosswalkdata.license.EntitlementGrant;
import com.crosswalkdata.license.EntitlementId;
import com.crosswalkdata.license.InstanceLimit;
import com.crosswalkdata.license.LicenseEnforcement;
import com.crosswalkdata.license.LicenseKey;
import com.crosswalkdata.license.LicensePayload;
import com.crosswalkdata.license.LicenseStore;
import com.crosswalkdata.license.LicenseVerifier;
import com.crosswalkdata.license.MachineFingerprint;
import com.crosswalkdata.license.TrustedKeys;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * CWBA-575: the server's installer with the real license library. A license key is signed with the test-only key pair
 * ({@link TestLicenseKeys}), step 1 gives this machine's request, the "issuer" here signs the activation for the fingerprint in it, and
 * step 2 installs it; then the state is LICENSED at once, without a restart.
 */
public class HelixLicenseInstallerTest {

  private static final long DAY = 24L * 60 * 60 * 1000;
  private static final String[] PROPERTIES = { LicenseStore.FILE_PROPERTY, "crosswalk.license.publicKeyFile",
    LicenseEnforcement.LICENSE_KEY_SYSTEM_PROPERTY, "helix.license.server-safe", "KETTLE_HOME" };

  @Rule
  public TemporaryFolder temp = new TemporaryFolder();

  private final String[] saved = new String[ PROPERTIES.length ];
  private Path system;
  private KeyPair keys;
  private final HelixLicenseInstaller installer = new HelixLicenseInstaller();

  @Before
  public void isolate() throws Exception {
    for ( int i = 0; i < PROPERTIES.length; i++ ) {
      saved[ i ] = System.getProperty( PROPERTIES[ i ] );
      System.clearProperty( PROPERTIES[ i ] );
    }
    System.setProperty( "KETTLE_HOME", temp.newFolder( "home" ).getAbsolutePath() );
    system = temp.newFolder( "pentaho-solutions", "system" ).toPath();
    Files.createDirectories( system.resolve( HelixLicense.FOLDER ) );
    keys = TestLicenseKeys.pair();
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
  }

  private static KeyPair pair() throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance( "EC" );
    generator.initialize( 256 );
    return generator.generateKeyPair();
  }

  private LicensePayload payload( long end, int revision ) {
    long start = System.currentTimeMillis() - DAY;
    return LicensePayload.withEntitlements( UUID.randomUUID(), "Acme Corp", "ee", start, end, InstanceLimit.NONE,
      false, UUID.randomUUID(), revision, Arrays.asList( new EntitlementGrant( EntitlementId.HELIX_CORE, start, end ) ) )
      .withKeyId( TrustedKeys.idOf( keys.getPublic() ) );
  }

  private String licenseKey() throws Exception {
    return LicenseKey.sign( payload( System.currentTimeMillis() + 365 * DAY, 1 ), keys.getPrivate() ).encode();
  }

  /** What CrossWalk Data does with a request: sign an activation for the license and the machine in it. */
  private String answer( String requestCode, KeyPair signer ) throws Exception {
    ActivationRequest request = ActivationRequest.decode( requestCode );
    return Activation.sign( request.getEntitlement().getPayload(), UUID.randomUUID(), System.currentTimeMillis(),
      request.getFingerprint(), signer.getPrivate() ).encode();
  }

  @Test
  public void bothStepsInstallTheLicenseAndItIsReadAtOnce() throws Exception {
    assertFalse( installer.pending().isPresent() );
    String request = installer.request( licenseKey() );
    assertTrue( request, request.startsWith( ActivationRequest.PREFIX ) );
    assertEquals( "the request is kept until it is answered", request, installer.pending().orElse( null ) );

    LicenseInstaller.Installed installed = installer.activate( answer( request, keys ) );
    Map<String, Object> status = installed.status();
    assertEquals( "LICENSED", status.get( "state" ) );
    assertEquals( "file", status.get( "source" ) );
    assertTrue( installed.licenseId() != null && !installed.licenseId().isEmpty() );
    assertFalse( "answered: nothing pending", installer.pending().isPresent() );
    assertEquals( "the server's own state, not only the answer", "LICENSED",
      HelixLicense.get().status().getState().getKind().name() );
    assertTrue( Files.isRegularFile( system.resolve( HelixLicense.FOLDER ).resolve( HelixLicense.FILE_NAME ) ) );
  }

  @Test
  public void aRenewalIsAnActivationOnItsOwn() throws Exception {
    installer.activate( answer( installer.request( licenseKey() ), keys ) );
    // a renewal: a later revision, a new end, the same machine; no step 1
    LicensePayload renewed = payload( System.currentTimeMillis() + 2 * 365 * DAY, 2 );
    String code = Activation.sign( renewed, UUID.randomUUID(), System.currentTimeMillis(),
      MachineFingerprint.ofThisMachine( renewed.getLicenseId() ), keys.getPrivate() ).encode();
    Map<String, Object> status = installer.activate( code ).status();
    assertEquals( "LICENSED", status.get( "state" ) );
    @SuppressWarnings( "unchecked" )
    Map<String, Object> license = (Map<String, Object>) status.get( "license" );
    assertEquals( 2L, license.get( "revision" ) );
  }

  @Test
  public void anActivationSignedByAnotherKeyIsRefusedAndNothingIsWritten() throws Exception {
    String request = installer.request( licenseKey() );
    try {
      installer.activate( answer( request, pair() ) );
      fail( "expected a refusal" );
    } catch ( LicenseInstallException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "key" ) || e.getMessage().contains( "signature" ) );
    }
    assertFalse( Files.exists( system.resolve( HelixLicense.FOLDER ).resolve( HelixLicense.FILE_NAME ) ) );
    assertEquals( "still waiting for its answer", request, installer.pending().orElse( null ) );
    assertEquals( "NOT_LICENSED", HelixLicense.get().reload().getState().getKind().name() );
  }

  @Test
  public void anActivationForAnotherMachineIsRefused() throws Exception {
    LicensePayload p = payload( System.currentTimeMillis() + 365 * DAY, 1 );
    // a fingerprint is bound to its license id: one made for another license doesn't match this machine for this one
    MachineFingerprint elsewhere = MachineFingerprint.ofThisMachine( UUID.randomUUID() );
    String code = Activation.sign( p, UUID.randomUUID(), System.currentTimeMillis(), elsewhere, keys.getPrivate() )
      .encode();
    try {
      installer.activate( code );
      fail( "expected a refusal" );
    } catch ( LicenseInstallException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "another machine" ) );
    }
    assertFalse( Files.exists( system.resolve( HelixLicense.FOLDER ).resolve( HelixLicense.FILE_NAME ) ) );
  }

  @Test
  public void aKeyFromAnotherIssuerIsRefusedAtStepOne() throws Exception {
    KeyPair other = pair();
    String foreign = LicenseKey.sign( payload( System.currentTimeMillis() + 365 * DAY, 1 ).withKeyId(
      TrustedKeys.idOf( other.getPublic() ) ), other.getPrivate() ).encode();
    try {
      installer.request( foreign );
      fail( "expected a refusal" );
    } catch ( LicenseInstallException e ) {
      assertFalse( "the key is never echoed", e.getMessage().contains( foreign.substring( 10, 40 ) ) );
    }
    assertFalse( installer.pending().isPresent() );
  }

  /** A library that trusts no key (a damaged jar): said plainly, and nothing is kept or written. */
  @Test
  public void withoutATrustedKeyItSaysSoAndNothingInstalls() throws Exception {
    String key = licenseKey();
    String activation = answer( ActivationRequest.forThisMachine( LicenseKey.decode( key ) ).encode(), keys );
    HelixLicenseInstaller noKey = new HelixLicenseInstaller() {
      @Override
      protected LicenseVerifier verifier() {
        return new LicenseVerifier( keys.getPublic(), TrustedKeys.none() );
      }
    };
    try {
      noKey.request( key );
      fail( "step 1: expected a refusal" );
    } catch ( LicenseInstallException e ) {
      assertEquals( HelixLicenseInstaller.NO_TRUSTED_KEY, e.getMessage() );
    }
    try {
      noKey.activate( activation );
      fail( "step 2: expected a refusal" );
    } catch ( LicenseInstallException e ) {
      assertEquals( HelixLicenseInstaller.NO_TRUSTED_KEY, e.getMessage() );
    }
    assertFalse( noKey.pending().isPresent() );
    assertFalse( Files.exists( system.resolve( HelixLicense.FOLDER ).resolve( HelixLicense.FILE_NAME ) ) );
  }

  /** The setting earlier versions read names another key: it changes nothing, that key's licenses are refused. */
  @Test
  public void theOldKeyFileSettingChangesNothing() throws Exception {
    KeyPair other = pair();
    Path otherFile = system.resolve( "other.der" );
    Files.write( otherFile, other.getPublic().getEncoded() );
    System.setProperty( "crosswalk.license.publicKeyFile", otherFile.toString() );
    String foreign = LicenseKey.sign( payload( System.currentTimeMillis() + 365 * DAY, 1 ).withKeyId(
      TrustedKeys.idOf( other.getPublic() ) ), other.getPrivate() ).encode();
    try {
      installer.request( foreign );
      fail( "expected a refusal" );
    } catch ( LicenseInstallException e ) {
      assertFalse( e.getMessage(), e.getMessage().equals( HelixLicenseInstaller.NO_TRUSTED_KEY ) );
    }
    assertFalse( installer.pending().isPresent() );
  }

  @Test
  public void cancelForgetsTheRequest() throws Exception {
    installer.request( licenseKey() );
    installer.cancel();
    assertFalse( installer.pending().isPresent() );
  }
}
