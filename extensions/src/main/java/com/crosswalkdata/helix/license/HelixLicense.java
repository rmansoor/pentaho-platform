/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

import com.crosswalkdata.license.EntitlementGrant;
import com.crosswalkdata.license.LicenseEnforcement;
import com.crosswalkdata.license.LicensePayload;
import com.crosswalkdata.license.LicenseState;
import com.crosswalkdata.license.LicenseStatus;
import com.crosswalkdata.license.LicenseStore;
import com.crosswalkdata.license.LicenseValidationResult;
import com.crosswalkdata.license.LicenseVerifier;
import com.crosswalkdata.license.ProductTexts;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Helix's license (CWBA-574): read with the crosswalk-license library in its server-safe mode (never ends the
 * process, never takes a process slot), kept in memory, and shown in Administration > License, the log and
 * {@code GET /api/license}. Nothing is blocked here.
 *
 * <p>The license file is {@code pentaho-solutions/system/helix-license/.helix-license} unless {@code
 * -Dhelix.license.file} or {@code HELIX_LICENSE_FILE} names another; never PDI's {@code ~/.kettle}. The trusted public
 * key is {@code system/helix-license/license-public-key.der} unless {@code -Dcrosswalk.license.publicKeyFile} or
 * {@code CROSSWALK_LICENSE_PUBLIC_KEY_FILE} names another (the library ships none).
 *
 * <p>The state is read again when the license file, its folder (an activation dropped there) or the inline license
 * changes, checked at most every {@value #CHECK_INTERVAL_MILLIS} ms, and at least every {@value #MAX_AGE_MILLIS} ms
 * (a license ending, a clock set back). {@link #reload()} reads it at once (after an install).
 *
 * <p>No license text, activation or request code is ever logged or returned.
 */
public final class HelixLicense {

  public static final String FOLDER = "helix-license";
  public static final String FILE_NAME = ".helix-license";
  public static final String PUBLIC_KEY_FILE_NAME = "license-public-key.der";

  static final long CHECK_INTERVAL_MILLIS = 5_000;
  static final long MAX_AGE_MILLIS = 10 * 60_000;

  private static volatile HelixLicense instance;

  private final Supplier<LicenseStatus> reader;
  private final LongSupplier clock;

  private LicenseStatus cached;
  private Object cachedFingerprint;
  private long readAt;
  private long checkedAt;
  /** How many times the license was read: changes on every read, also two in the same millisecond. */
  private long reads;

  HelixLicense( Supplier<LicenseStatus> reader, LongSupplier clock ) {
    this.reader = Objects.requireNonNull( reader, "reader" );
    this.clock = Objects.requireNonNull( clock, "clock" );
  }

  /** The server's license; {@link #configure(Path)} first, at start-up. */
  public static HelixLicense get() {
    HelixLicense current = instance;
    if ( current == null ) {
      synchronized ( HelixLicense.class ) {
        if ( instance == null ) {
          instance = new HelixLicense( LicenseEnforcement::status, System::currentTimeMillis );
        }
        current = instance;
      }
    }
    return current;
  }

  /**
   * Server-safe mode, and the license file and trusted key in the server's {@code system} folder unless set already.
   * Called once at start-up, before the first read.
   */
  public static void configure( Path systemFolder ) {
    LicenseEnforcement.setServerSafe( true );
    // the library's messages send a person to Helix's own places, not to PDI's Spoon and license.sh
    ProductTexts.set( "Helix", "helix-license.sh", "helix-license.bat", "Administration > License in the console",
      "it is no longer licensed" );
    Path folder = systemFolder.resolve( FOLDER );
    if ( !LicenseStore.isFileConfigured() ) {
      System.setProperty( LicenseStore.FILE_PROPERTY, folder.resolve( FILE_NAME ).toAbsolutePath().toString() );
    }
    Path key = folder.resolve( PUBLIC_KEY_FILE_NAME );
    if ( blank( System.getProperty( LicenseVerifier.PUBLIC_KEY_FILE_PROPERTY ) )
      && blank( System.getenv( LicenseVerifier.PUBLIC_KEY_FILE_ENV ) ) && Files.isRegularFile( key ) ) {
      System.setProperty( LicenseVerifier.PUBLIC_KEY_FILE_PROPERTY, key.toAbsolutePath().toString() );
    }
  }

  /** The license's status, read again when something changed (see the class description). */
  public synchronized LicenseStatus status() {
    long now = clock.getAsLong();
    if ( cached != null && now - checkedAt < CHECK_INTERVAL_MILLIS && now - readAt < MAX_AGE_MILLIS ) {
      return cached;
    }
    checkedAt = now;
    Object fingerprint = fingerprint();
    if ( cached == null || !fingerprint.equals( cachedFingerprint ) || now - readAt >= MAX_AGE_MILLIS ) {
      read( fingerprint, now );
    }
    return cached;
  }

  /** Reads the license again now (after an install or renewal) and returns its status. */
  public synchronized LicenseStatus reload() {
    long now = clock.getAsLong();
    checkedAt = now;
    read( fingerprint(), now );
    return cached;
  }

  /** When the status was last read (epoch millis). */
  public synchronized long readAt() {
    return readAt;
  }

  /** Changes each time the license is read again (CWBA-576: cached answers built on the last read are then stale). */
  public synchronized long reads() {
    return reads;
  }

  private void read( Object fingerprint, long now ) {
    reads++;
    cached = reader.get();
    cachedFingerprint = fingerprint;
    readAt = now;
  }

  /** What, when changed, means the license must be read again. */
  static Object fingerprint() {
    List<Object> parts = new ArrayList<>();
    Path file = LicenseStore.getLicenseFilePath();
    parts.add( file.toString() );
    parts.add( attributes( file ) );
    parts.add( attributes( file.toAbsolutePath().getParent() ) );
    String inline = first( System.getProperty( LicenseEnforcement.LICENSE_KEY_SYSTEM_PROPERTY ),
      System.getenv( LicenseEnforcement.LICENSE_KEY_ENV ) );
    parts.add( inline == null ? 0 : inline.hashCode() );
    String key = first( System.getProperty( LicenseVerifier.PUBLIC_KEY_FILE_PROPERTY ),
      System.getenv( LicenseVerifier.PUBLIC_KEY_FILE_ENV ) );
    parts.add( key );
    parts.add( key == null ? "" : attributes( Path.of( key ) ) );
    return parts;
  }

  private static String attributes( Path path ) {
    if ( path == null ) {
      return "";
    }
    try {
      BasicFileAttributes a = Files.readAttributes( path, BasicFileAttributes.class );
      return a.lastModifiedTime().toMillis() + ":" + a.size();
    } catch ( IOException | RuntimeException e ) {
      return "missing";
    }
  }

  // --- what is shown -----------------------------------------------------------------------------------------------

  /** The JSON of {@code GET /api/license} (the shape is fixed, see the CWBA-574 test plan). */
  public static Map<String, Object> toJson( LicenseStatus status, long checkedAt ) {
    LicenseState state = status.getState();
    Map<String, Object> json = new LinkedHashMap<>();
    json.put( "state", state.getKind().name() );
    json.put( "status", status.getResult().map( r -> r.getStatus().name() ).orElse( "UNREADABLE" ) );
    json.put( "reason", reason( status ) );
    json.put( "source", status.getSource().name().toLowerCase( java.util.Locale.ROOT ) );
    json.put( "checkedAt", Instant.ofEpochMilli( checkedAt ).toString() );
    json.put( "warnings", warnings( status ) );
    json.put( "license", status.getPayload().map( p -> license( p, status.getResult().get() ) ).orElse( null ) );
    return json;
  }

  private static String reason( LicenseStatus status ) {
    String reason = status.getState().getReason();
    if ( reason.isEmpty() && !status.getState().isUsable() ) {
      reason = status.getResult().map( LicenseValidationResult::getMessage ).orElse( "" );
    }
    return reason;
  }

  /** The warnings shown with the license: a clock set back, a license ending or in its grace period. */
  public static List<Map<String, String>> warnings( LicenseStatus status ) {
    List<Map<String, String>> warnings = new ArrayList<>();
    if ( status.isClockSetBack() ) {
      warnings.add( warning( "CLOCK_BACK", "The system clock is earlier than a time this server has already seen."
        + " Correct the clock; nothing is blocked." ) );
    }
    LicenseValidationResult result = status.getResult().orElse( null );
    if ( result != null && result.isValid() && result.isInGracePeriod() ) {
      warnings.add( warning( "GRACE", status.getState().getReason() ) );
    } else if ( status.getState().getKind() == LicenseState.Kind.ENDING ) {
      warnings.add( warning( "ENDING", status.getState().getReason() ) );
    }
    return warnings;
  }

  private static Map<String, String> warning( String code, String text ) {
    Map<String, String> w = new LinkedHashMap<>();
    w.put( "code", code );
    w.put( "text", text );
    return w;
  }

  private static Map<String, Object> license( LicensePayload p, LicenseValidationResult result ) {
    Map<String, Object> json = new LinkedHashMap<>();
    json.put( "id", p.getLicenseId() == null ? null : p.getLicenseId().toString() );
    json.put( "customer", p.getCustomerId() );
    json.put( "edition", p.getEdition() );
    json.put( "trial", p.isTrial() );
    json.put( "issuedAt", date( p.getIssuedAt() ) );
    json.put( "endsAt", p.isPerpetual() ? null : date( p.getExpiresAt() ) );
    json.put( "graceEndsAt", result.isInGracePeriod() ? date( result.getGraceEndsAt() ) : null );
    json.put( "keyId", p.getKeyId() );
    json.put( "revision", p.hasEntitlements() ? p.getRevision() : null );
    List<Map<String, Object>> grants = new ArrayList<>();
    long now = System.currentTimeMillis();
    for ( EntitlementGrant g : p.getEntitlements() ) {
      Map<String, Object> grant = new LinkedHashMap<>();
      grant.put( "id", g.getId().toString() );
      grant.put( "effectiveAt", date( g.getEffectiveAt() ) );
      grant.put( "endsAt", g.getExpiresAt() == 0 ? null : date( g.getExpiresAt() ) );
      grant.put( "count", g.isCounted() ? g.getCount() : null );
      grant.put( "unit", g.isCounted() ? g.getUnit() : null );
      grant.put( "active", g.isActive( now ) );
      grants.add( grant );
    }
    json.put( "grants", grants );
    json.put( "instances", p.getInstanceLimit().isLimited() ? p.getInstanceLimit().describe() : null );
    return json;
  }

  /** The start-up log line: state, customer, end and grant ids only. */
  public static String logLine( LicenseStatus status ) {
    StringBuilder line = new StringBuilder( "Helix license: " ).append( status.getState().getKind() );
    LicensePayload p = status.getPayload().orElse( null );
    if ( p == null ) {
      String reason = reason( status );
      return line.append( reason.isEmpty() ? "" : " (" + reason + ")" ).append( ". Nothing is blocked." ).toString();
    }
    line.append( ", customer " ).append( p.getCustomerId() );
    line.append( ", ends " ).append( p.isPerpetual() ? "never" : date( p.getExpiresAt() ) );
    if ( !p.getEntitlements().isEmpty() ) {
      List<String> ids = new ArrayList<>();
      for ( EntitlementGrant g : p.getEntitlements() ) {
        ids.add( g.getId().toString() );
      }
      line.append( ", grants " ).append( String.join( ", ", ids ) );
    }
    if ( !status.getState().isUsable() ) {
      line.append( " (" ).append( reason( status ) ).append( ")" );
    }
    return line.append( ". Nothing is blocked." ).toString();
  }

  private static String date( long millis ) {
    return millis == 0 ? null : Instant.ofEpochMilli( millis ).atZone( ZoneOffset.UTC ).toLocalDate().toString();
  }

  private static boolean blank( String s ) {
    return s == null || s.isBlank();
  }

  private static String first( String a, String b ) {
    return !blank( a ) ? a : !blank( b ) ? b : null;
  }

  /** For tests. */
  static void reset() {
    instance = null;
  }
}
