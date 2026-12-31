/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

import com.crosswalkdata.license.EntitlementId;
import com.crosswalkdata.license.LicenseEnforcement;
import com.crosswalkdata.license.EntitlementGrant;
import com.crosswalkdata.license.LicenseState;
import com.crosswalkdata.license.LicenseStatus;
import com.crosswalkdata.license.LicenseValidationResult;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * One license answer for all Helix plugins (CWBA-576): the state of one license id (a plugin's {@code license} in its
 * manifest, for example {@code helix.studio-reporting}), with the reason and the end date. Plugins never read license
 * files themselves: they ask this, through studio-common's {@code HelixLicenses}, and the console asks
 * {@code GET /api/plugin-manager/v1/licenses}, so all of them see the same answer.
 *
 * <p>It is a {@code Function<String, Map<String, Object>>} so only JDK types cross the plugin boundary, as with
 * studio-common's table contract: a plugin keeps its own class loader and needs neither the license library nor this
 * class. The bean is {@value #BEAN} in {@code pentahoObjects.spring.xml}, {@code PentahoSystem.get( Function.class,
 * "helixLicenses", null )}.
 *
 * <p>The answer, always the same keys:
 * <ul>
 *   <li>{@code licenseId}: as asked;</li>
 *   <li>{@code state}: {@code LICENSED}, {@code TRIAL}, {@code ENDING}, {@code ENDED}, {@code NOT_LICENSED}, or
 *   {@code NOT_REQUIRED} for {@code none} (a plugin that needs no license);</li>
 *   <li>{@code usable}: whether the plugin may be used fully now (LICENSED, TRIAL, ENDING, NOT_REQUIRED);</li>
 *   <li>{@code reason}: a sentence for an administrator, in the caller's language (CWBA-1278: en, de, es, fr,
 *   zh-CN; others get English), empty when there is nothing to say;</li>
 *   <li>{@code reasonCode}: the same as a stable code, for support and for plugins with their own words (CWBA-1278):
 *   {@code NO_LICENSE}, {@code NOT_ACTIVATED}, {@code WRONG_MACHINE}, {@code INVALID_LICENSE}, {@code CLOCK_BACK},
 *   {@code NOT_INCLUDED}, {@code NOT_YET_ACTIVE}, {@code ENDED}, {@code ENDING}, {@code GRACE}, {@code TRIAL},
 *   {@code NOT_A_LICENSE_ID}, {@code CHECK_FAILED}; empty when there is nothing to say;</li>
 *   <li>{@code endsAt}: {@code yyyy-mm-dd} (UTC), or null when it doesn't end or isn't licensed.</li>
 * </ul>
 *
 * <p>Answers are cached, and forgotten whenever {@link HelixLicense} reads the license again (a change to the file,
 * an install, a renewal, or at the latest after 10 minutes), so plugins see a new license without a restart. It never
 * blocks anything itself: what a plugin does without a license is that plugin's rule (CWBA-577).
 */
public final class HelixLicenses implements Function<String, Map<String, Object>> {

  public static final String BEAN = "helixLicenses";
  public static final String NONE = "none";
  public static final String NOT_REQUIRED = "NOT_REQUIRED";

  private static volatile HelixLicenses instance;

  private final HelixLicense license;
  private final Function<EntitlementId, LicenseState> stateOf;
  /** What is kept per license id until the license is read again; the sentence is made per call (language, name). */
  private record Facts( String state, boolean usable, String code, long date, long endsAt ) { }

  private final Map<String, Facts> answers = new ConcurrentHashMap<>();
  private long answersFor = Long.MIN_VALUE;

  HelixLicenses( HelixLicense license, Function<EntitlementId, LicenseState> stateOf ) {
    this.license = Objects.requireNonNull( license, "license" );
    this.stateOf = Objects.requireNonNull( stateOf, "stateOf" );
  }

  /** The server's; the bean {@value #BEAN}. */
  public static HelixLicenses get() {
    HelixLicenses current = instance;
    if ( current == null ) {
      synchronized ( HelixLicenses.class ) {
        if ( instance == null ) {
          instance = new HelixLicenses( HelixLicense.get(), LicenseEnforcement::state );
        }
        current = instance;
      }
    }
    return current;
  }

  /** The answer for {@code licenseId}, in the caller's language; never null, never throws. */
  @Override
  public Map<String, Object> apply( String licenseId ) {
    return answer( licenseId, null, callerLocale() );
  }

  /**
   * The answer for {@code licenseId}, its sentence naming {@code pluginName} (or the license id when null) in
   * {@code locale}; never null, never throws.
   */
  public Map<String, Object> answer( String licenseId, String pluginName, java.util.Locale locale ) {
    String id = licenseId == null ? "" : licenseId.trim();
    if ( id.isEmpty() || NONE.equals( id ) ) {
      return answer( id.isEmpty() ? NONE : id, new Facts( NOT_REQUIRED, true, "", 0, 0 ), null, locale, null );
    }
    EntitlementId entitlement;
    try {
      entitlement = EntitlementId.of( id ); // the library's own rule for a license id
    } catch ( IllegalArgumentException e ) {
      return answer( id, new Facts( LicenseState.Kind.NOT_LICENSED.name(), false, "NOT_A_LICENSE_ID", 0, 0 ), pluginName,
        locale, null );
    }
    synchronized ( this ) {
      license.status(); // reads the license again if it changed (at most every few seconds)
      long reads = license.reads();
      if ( reads != answersFor ) {
        answers.clear();
        answersFor = reads;
      }
    }
    Facts cached = answers.get( id );
    if ( cached != null ) {
      return answer( id, cached, pluginName, locale, null );
    }
    LicenseState state;
    try {
      state = stateOf.apply( entitlement );
    } catch ( RuntimeException e ) {
      // not cached: asked again next time, so a passing problem doesn't stay until the license is read again
      return answer( id, new Facts( LicenseState.Kind.NOT_LICENSED.name(), false, "CHECK_FAILED", 0, 0 ), pluginName,
        locale, e.getMessage() );
    }
    Facts fresh = facts( state, entitlement );
    Facts earlier = answers.putIfAbsent( id, fresh );
    return answer( id, earlier == null ? fresh : earlier, pluginName, locale, null );
  }

  /** The state, and which of the CWBA-1278 reasons applies, from the reader's public answers. */
  private Facts facts( LicenseState state, EntitlementId entitlement ) {
    LicenseStatus status;
    try {
      status = license.status();
    } catch ( RuntimeException e ) {
      status = null;
    }
    java.util.Optional<LicenseValidationResult> result = status == null ? java.util.Optional.empty() : status.getResult();
    long endsAt = state.getEndsAt();
    String code;
    long date = endsAt;
    switch ( state.getKind() ) {
      case LICENSED:
        code = "";
        break;
      case TRIAL:
        code = "TRIAL";
        break;
      case ENDING:
        if ( result.isPresent() && result.get().isInGracePeriod() ) {
          code = "GRACE";
          date = result.get().getGraceEndsAt();
        } else {
          code = "ENDING";
        }
        break;
      case ENDED:
        code = "ENDED";
        break;
      default:
        code = notLicensed( status, result, entitlement );
        if ( "NOT_YET_ACTIVE".equals( code ) ) {
          date = result.flatMap( r -> java.util.Optional.ofNullable( r.getPayload() ) ).flatMap( p -> p.entitlement( entitlement ) )
            .map( EntitlementGrant::getEffectiveAt ).orElse( 0L );
        }
    }
    return new Facts( state.getKind().name(), state.isUsable(), code, date, endsAt );
  }

  private static String notLicensed( LicenseStatus status, java.util.Optional<LicenseValidationResult> result,
                                     EntitlementId entitlement ) {
    if ( result.isEmpty() ) {
      // nothing installed, or an installed license that couldn't be read at all
      return status == null || status.getSource() == LicenseStatus.Source.NONE ? "NO_LICENSE" : "INVALID_LICENSE";
    }
    switch ( result.get().getStatus() ) {
      case NOT_INSTALLED:
        return "NO_LICENSE";
      case NOT_ACTIVATED:
        return "NOT_ACTIVATED";
      case WRONG_MACHINE:
        return "WRONG_MACHINE";
      case CLOCK_ROLLBACK:
        return "CLOCK_BACK";
      case INVALID_SIGNATURE:
      case MALFORMED:
        return "INVALID_LICENSE";
      case EXPIRED:
        return "ENDED";
      default:
        break;
    }
    java.util.Optional<EntitlementGrant> grant = java.util.Optional.ofNullable( result.get().getPayload() )
      .flatMap( p -> p.entitlement( entitlement ) );
    if ( grant.isPresent() && grant.get().getEffectiveAt() > System.currentTimeMillis() ) {
      return "NOT_YET_ACTIVE";
    }
    return "NOT_INCLUDED";
  }

  private static java.util.Locale callerLocale() {
    try {
      java.util.Locale l = org.pentaho.platform.util.messages.LocaleHelper.getLocale();
      return l == null ? java.util.Locale.ENGLISH : l;
    } catch ( RuntimeException | LinkageError e ) {
      return java.util.Locale.ENGLISH;
    }
  }

  private static Map<String, Object> answer( String id, Facts f, String pluginName, java.util.Locale locale,
                                             String detail ) {
    Map<String, Object> a = new LinkedHashMap<>();
    a.put( "licenseId", id );
    a.put( "state", f.state() );
    a.put( "usable", f.usable() );
    a.put( "reason", sentence( f.code(), pluginName == null || pluginName.isBlank() ? id : pluginName, f.date(), locale,
      detail ) );
    a.put( "reasonCode", f.code() );
    a.put( "endsAt", f.endsAt() == 0 ? null : day( f.endsAt() ).toString() );
    return Collections.unmodifiableMap( a );
  }

  private static java.time.LocalDate day( long millis ) {
    return Instant.ofEpochMilli( millis ).atZone( ZoneOffset.UTC ).toLocalDate();
  }

  /** CWBA-1278: the sentence for {@code code}, naming {@code plugin}, in {@code locale} (English when unknown). */
  static String sentence( String code, String plugin, long date, java.util.Locale locale, String detail ) {
    if ( code == null || code.isEmpty() ) {
      return "";
    }
    java.util.Locale l = locale == null ? java.util.Locale.ENGLISH : locale;
    java.util.ResourceBundle texts;
    try {
      texts = java.util.ResourceBundle.getBundle( "com.crosswalkdata.helix.license.reasons", l,
        HelixLicenses.class.getClassLoader(), java.util.ResourceBundle.Control.getNoFallbackControl(
          java.util.ResourceBundle.Control.FORMAT_PROPERTIES ) );
    } catch ( java.util.MissingResourceException e ) {
      texts = java.util.ResourceBundle.getBundle( "com.crosswalkdata.helix.license.reasons", java.util.Locale.ROOT,
        HelixLicenses.class.getClassLoader() );
    }
    String pattern = texts.containsKey( code ) ? texts.getString( code ) : code;
    String when = date == 0 ? "" : java.time.format.DateTimeFormatter.ofLocalizedDate( java.time.format.FormatStyle.LONG )
      .withLocale( l ).format( day( date ) );
    return new java.text.MessageFormat( pattern, l ).format( new Object[] { plugin, when, detail == null ? "" : detail } );
  }

  /** For tests. */
  static void reset() {
    instance = null;
  }
}
