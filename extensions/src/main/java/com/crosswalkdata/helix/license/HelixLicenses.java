/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.license;

import com.crosswalkdata.license.EntitlementId;
import com.crosswalkdata.license.LicenseEnforcement;
import com.crosswalkdata.license.LicenseState;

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
 *   <li>{@code reason}: a sentence for an administrator, empty when there is nothing to say;</li>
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
  private final Map<String, Map<String, Object>> answers = new ConcurrentHashMap<>();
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

  /** The answer for {@code licenseId}; never null, never throws. */
  @Override
  public Map<String, Object> apply( String licenseId ) {
    String id = licenseId == null ? "" : licenseId.trim();
    if ( id.isEmpty() || NONE.equals( id ) ) {
      return answer( id.isEmpty() ? NONE : id, NOT_REQUIRED, true, "", 0 );
    }
    EntitlementId entitlement;
    try {
      entitlement = EntitlementId.of( id ); // the library's own rule for a license id
    } catch ( IllegalArgumentException e ) {
      return answer( id, LicenseState.Kind.NOT_LICENSED.name(), false, "\"" + id + "\" is not a license id.", 0 );
    }
    synchronized ( this ) {
      license.status(); // reads the license again if it changed (at most every few seconds)
      long reads = license.reads();
      if ( reads != answersFor ) {
        answers.clear();
        answersFor = reads;
      }
    }
    Map<String, Object> cached = answers.get( id );
    if ( cached != null ) {
      return cached;
    }
    LicenseState state;
    try {
      state = stateOf.apply( entitlement );
    } catch ( RuntimeException e ) {
      // not cached: asked again next time, so a passing problem doesn't stay until the license is read again
      return answer( id, LicenseState.Kind.NOT_LICENSED.name(), false, "The license could not be checked: "
        + e.getMessage(), 0 );
    }
    Map<String, Object> fresh = answer( id, state.getKind().name(), state.isUsable(), state.getReason(),
      state.getEndsAt() );
    Map<String, Object> earlier = answers.putIfAbsent( id, fresh );
    return earlier == null ? fresh : earlier;
  }

  private static Map<String, Object> answer( String id, String state, boolean usable, String reason, long endsAt ) {
    Map<String, Object> a = new LinkedHashMap<>();
    a.put( "licenseId", id );
    a.put( "state", state );
    a.put( "usable", usable );
    a.put( "reason", reason == null ? "" : reason );
    a.put( "endsAt", endsAt == 0 ? null : Instant.ofEpochMilli( endsAt ).atZone( ZoneOffset.UTC ).toLocalDate()
      .toString() );
    return Collections.unmodifiableMap( a );
  }

  /** For tests. */
  static void reset() {
    instance = null;
  }
}
