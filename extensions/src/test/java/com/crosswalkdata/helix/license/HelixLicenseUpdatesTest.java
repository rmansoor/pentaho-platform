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
import com.crosswalkdata.license.TrustedKeys;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWDI-536: a linked server fetches and installs a newer revision of its own activation; a fake portal answers. */
public class HelixLicenseUpdatesTest {

  private static final long DAY = 24L * 60 * 60 * 1000;
  private static final String TOKEN = "pdil_test-link-token";
  private static final String[] PROPERTIES = { LicenseStore.FILE_PROPERTY, LicenseVerifier.PUBLIC_KEY_FILE_PROPERTY,
    LicenseEnforcement.LICENSE_KEY_SYSTEM_PROPERTY, LicenseEnforcement.SERVER_SAFE_PROPERTY, "KETTLE_HOME" };

  @Rule
  public TemporaryFolder temp = new TemporaryFolder();

  private final String[] saved = new String[ PROPERTIES.length ];
  private final HelixLicenseInstaller installer = new HelixLicenseInstaller();
  private final List<String> requests = new ArrayList<>();
  private final List<HelixLicenseUpdates.Result> audited = new ArrayList<>();
  private Path system;
  private KeyPair keys;
  private HttpServer portal;
  private int status = 204;
  private String body = "";
  private Optional<HelixLicenseUpdates.Link> link;

  @Before
  public void isolate() throws Exception {
    for ( int i = 0; i < PROPERTIES.length; i++ ) {
      saved[ i ] = System.getProperty( PROPERTIES[ i ] );
      System.clearProperty( PROPERTIES[ i ] );
    }
    System.setProperty( "KETTLE_HOME", temp.newFolder( "home" ).getAbsolutePath() );
    system = temp.newFolder( "pentaho-solutions", "system" ).toPath();
    Files.createDirectories( system.resolve( HelixLicense.FOLDER ) );
    keys = pair();
    Files.write( system.resolve( HelixLicense.FOLDER ).resolve( HelixLicense.PUBLIC_KEY_FILE_NAME ),
      keys.getPublic().getEncoded() );
    HelixLicense.configure( system );
    portal = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
    portal.createContext( "/", exchange -> {
      requests.add( exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
        + exchange.getRequestHeaders().getFirst( "Authorization" ) );
      byte[] b = body.getBytes( StandardCharsets.UTF_8 );
      exchange.sendResponseHeaders( status, status == 204 ? -1 : b.length );
      if ( status != 204 ) {
        exchange.getResponseBody().write( b );
      }
      exchange.close();
    } );
    portal.start();
    link = Optional.of( new HelixLicenseUpdates.Link( URI.create( "http://127.0.0.1:" + portal.getAddress().getPort() + "/" ),
      TOKEN ) );
  }

  @After
  public void restore() {
    portal.stop( 0 );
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

  private final UUID licenseId = UUID.randomUUID();
  private final UUID orgId = UUID.randomUUID();
  private final long issued = System.currentTimeMillis() - DAY;

  private LicensePayload payload( long end, int revision ) {
    return payload( licenseId, orgId, end, revision );
  }

  private LicensePayload payload( UUID license, UUID org, long end, int revision ) {
    return LicensePayload.withEntitlements( license, "Acme Corp", "helix", issued, end, InstanceLimit.NONE, false,
      org, revision, Arrays.asList( new EntitlementGrant( EntitlementId.HELIX_CORE, issued, end ) ) )
      .withKeyId( TrustedKeys.idOf( keys.getPublic() ) );
  }

  /** Installs revision 1, as Administration > License does; answers the installed activation. */
  private Activation installRevisionOne() throws Exception {
    String request = installer.request( LicenseKey.sign( payload( System.currentTimeMillis() + 365 * DAY, 1 ),
      keys.getPrivate() ).encode() );
    ActivationRequest r = ActivationRequest.decode( request );
    installer.activate( Activation.sign( r.getEntitlement().getPayload(), UUID.randomUUID(), System.currentTimeMillis(),
      r.getFingerprint(), keys.getPrivate() ).encode() );
    return HelixLicense.get().status().getResult().get().getActivation();
  }

  /** What the portal gives out after staff change the license: the same activation, a new revision. */
  private String revision( Activation installed, long end, int revision, KeyPair signer ) throws Exception {
    return Activation.sign( payload( end, revision ), installed.getActivationId(), System.currentTimeMillis(),
      installed.getFingerprint(), signer.getPrivate() ).encode();
  }

  private void answer( Activation installed, String code, long revision ) {
    status = 200;
    body = "{\"activation\":\"" + installed.getActivationId() + "\",\"licenseId\":\"" + licenseId + "\",\"revision\":"
      + revision + ",\"code\":\"" + code + "\"}";
  }

  private HelixLicenseUpdates updates() {
    return new HelixLicenseUpdates( () -> link, () -> HelixLicense.get().status(), () -> installer,
      HttpClient.newBuilder().connectTimeout( Duration.ofSeconds( 5 ) ).build(), audited::add );
  }

  private long installedRevision() {
    return HelixLicense.get().reload().getPayload().get().getRevision();
  }

  @Test
  public void aNewerRevisionIsFetchedWithTheLinkTokenAndInstalledAtOnce() throws Exception {
    Activation installed = installRevisionOne();
    long end = System.currentTimeMillis() + 3 * DAY;
    answer( installed, revision( installed, end, 2, keys ), 2 );

    HelixLicenseUpdates.Result r = updates().check();
    assertEquals( r.message(), HelixLicenseUpdates.Outcome.INSTALLED, r.outcome() );
    assertEquals( Long.valueOf( 1 ), r.revision() );
    assertEquals( Long.valueOf( 2 ), r.newRevision() );
    assertEquals( 2, installedRevision() );
    assertEquals( end, HelixLicense.get().status().getPayload().get().getExpiresAt() );
    assertEquals( Arrays.asList( "GET " + HelixLicenseUpdates.PATH + "?activation=" + installed.getActivationId()
      + "&revision=1 Bearer " + TOKEN ), requests );
    assertEquals( "the install is audited", 1, audited.size() );
    assertFalse( "no code in what is shown or logged", r.message().contains( "HELIXACT-" ) );
  }

  @Test
  public void aServerUpToDateInstallsNothing() throws Exception {
    installRevisionOne();
    HelixLicenseUpdates.Result r = updates().check();
    assertEquals( HelixLicenseUpdates.Outcome.UP_TO_DATE, r.outcome() );
    assertEquals( 1, installedRevision() );
    assertEquals( 1, requests.size() );
    assertTrue( audited.isEmpty() );
  }

  @Test
  public void anUnlinkedServerOrOneWithoutAnActivationAsksNothing() throws Exception {
    HelixLicenseUpdates.Result none = updates().check();
    assertEquals( HelixLicenseUpdates.Outcome.NO_ACTIVATION, none.outcome() );
    installRevisionOne();
    link = Optional.empty();
    assertEquals( HelixLicenseUpdates.Outcome.NOT_LINKED, updates().check().outcome() );
    assertTrue( requests.isEmpty() );
  }

  @Test
  public void refusalsAndFailuresLeaveTheLicenseAsItIs() throws Exception {
    installRevisionOne();
    HelixLicenseUpdates updates = updates();
    status = 401;
    assertEquals( HelixLicenseUpdates.Outcome.REFUSED, updates.check().outcome() );
    status = 404;
    assertEquals( HelixLicenseUpdates.Outcome.REFUSED, updates.check().outcome() );
    status = 500;
    assertEquals( HelixLicenseUpdates.Outcome.UNREACHABLE, updates.check().outcome() );
    status = 200;
    body = "not json";
    assertEquals( HelixLicenseUpdates.Outcome.UNREACHABLE, updates.check().outcome() );
    portal.stop( 0 );
    HelixLicenseUpdates.Result down = updates.check();
    assertEquals( HelixLicenseUpdates.Outcome.UNREACHABLE, down.outcome() );
    assertTrue( down.message(), down.message().contains( "stays as it is" ) );
    assertEquals( 1, installedRevision() );
    assertTrue( audited.isEmpty() );
  }

  @Test
  public void anotherActivationOrACodeTheReaderRefusesIsNotInstalled() throws Exception {
    Activation installed = installRevisionOne();
    long end = System.currentTimeMillis() + 3 * DAY;
    // an answer about another activation
    status = 200;
    body = "{\"activation\":\"" + UUID.randomUUID() + "\",\"revision\":2,\"code\":\"" + revision( installed, end, 2, keys ) + "\"}";
    assertEquals( HelixLicenseUpdates.Outcome.UNREACHABLE, updates().check().outcome() );
    // a code signed by another key
    answer( installed, revision( installed, end, 2, pair() ), 2 );
    HelixLicenseUpdates.Result r = updates().check();
    assertEquals( r.message(), HelixLicenseUpdates.Outcome.INSTALL_REFUSED, r.outcome() );
    assertFalse( r.message().contains( "HELIXACT-" ) );
    assertEquals( 1, installedRevision() );
    assertTrue( audited.isEmpty() );
  }

  @Test
  public void theIntervalComesFromPluginManagerProperties() throws Exception {
    Path p = temp.newFolder( "pm" ).toPath().resolve( "plugin-manager.properties" );
    assertEquals( 6.0, HelixLicenseUpdates.hours( p ), 0 );
    Files.writeString( p, "license-update-check-hours=0\n" );
    assertEquals( 0.0, HelixLicenseUpdates.hours( p ), 0 );
    Files.writeString( p, "license-update-check-hours=0.5\n" );
    assertEquals( 0.5, HelixLicenseUpdates.hours( p ), 0 );
    Files.writeString( p, "license-update-check-hours=often\n" );
    assertEquals( 6.0, HelixLicenseUpdates.hours( p ), 0 );
  }

  @Test
  public void onlyANewerRevisionOfTheSameLicenseAndOrganizationIsInstalled() throws Exception {
    Activation installed = installRevisionOne();
    long end = System.currentTimeMillis() + 3 * DAY;
    // another organization, same activation and license id
    answer( installed, Activation.sign( payload( licenseId, UUID.randomUUID(), end, 2 ), installed.getActivationId(),
      System.currentTimeMillis(), installed.getFingerprint(), keys.getPrivate() ).encode(), 2 );
    HelixLicenseUpdates.Result r = updates().check();
    assertEquals( HelixLicenseUpdates.Outcome.INSTALL_REFUSED, r.outcome() );
    assertTrue( r.message(), r.message().contains( "another license or organization" ) );
    // another license
    answer( installed, Activation.sign( payload( UUID.randomUUID(), orgId, end, 2 ), installed.getActivationId(),
      System.currentTimeMillis(), installed.getFingerprint(), keys.getPrivate() ).encode(), 2 );
    assertEquals( HelixLicenseUpdates.Outcome.INSTALL_REFUSED, updates().check().outcome() );
    // the same revision again, whatever the portal says the revision is
    answer( installed, revision( installed, end, 1, keys ), 5 );
    r = updates().check();
    assertEquals( HelixLicenseUpdates.Outcome.INSTALL_REFUSED, r.outcome() );
    assertTrue( r.message(), r.message().contains( "isn't newer" ) );
    assertEquals( 1, installedRevision() );
    assertEquals( licenseId, HelixLicense.get().status().getPayload().get().getLicenseId() );
    assertTrue( audited.isEmpty() );
  }

  @Test
  public void checksAreSpreadByTenPercentAndBackOffAfterFailuresUpToADay() {
    long six = Duration.ofHours( 6 ).toMillis();
    long day = Duration.ofHours( 24 ).toMillis();
    assertEquals( Math.round( six * 0.9 ), HelixLicenseUpdates.nextDelay( six, 0, 0.0 ) );
    assertEquals( Math.round( six * 1.1 ), HelixLicenseUpdates.nextDelay( six, 0, 1.0 ) );
    assertEquals( six, HelixLicenseUpdates.nextDelay( six, 0, 0.5 ) );
    assertEquals( "one failure doubles it", 2 * six, HelixLicenseUpdates.nextDelay( six, 1, 0.5 ) );
    assertEquals( 4 * six, HelixLicenseUpdates.nextDelay( six, 2, 0.5 ) );
    assertEquals( "at most a day", day, HelixLicenseUpdates.nextDelay( six, 3, 0.5 ) );
    assertEquals( day, HelixLicenseUpdates.nextDelay( six, 30, 0.5 ) );
    assertEquals( Math.round( day * 1.1 ), HelixLicenseUpdates.nextDelay( six, 30, 1.0 ) );
    long week = Duration.ofDays( 7 ).toMillis();
    assertEquals( "an interval longer than a day isn't shortened", week, HelixLicenseUpdates.nextDelay( week, 3, 0.5 ) );
    assertEquals( "the first check is spread too", Math.round( 120_000 * 0.9 ), HelixLicenseUpdates.jitter( 120_000, 0.0 ) );
  }
}
