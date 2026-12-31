/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A refusal from the license portal, split into what Helix says and what the portal said (CWBA-1233).
 * <p>
 * helix-plugin-core's {@code PortalClient} answers a refused call with Helix's own sentence for the HTTP status,
 * followed by {@code ": "} and the portal's API text when the portal sends one (for a refused token, how to send an
 * API token). That text is for developers, not for the person linking the server: the Plugins page shows the code's
 * own translated message, and the portal's text goes to the server log only. The exception is a 403 (CWBA-1434): the
 * page adds the portal's reason, as it is about the person's own account.
 * <p>
 * The sentences are helix-plugin-core's; {@code PortalRefusalTest} runs the real client against a local portal, so a
 * changed sentence fails a test rather than leaking the portal's text again.
 */
public record PortalRefusal( String code, int status, String message, String portalText ) {

  /** The link token was refused: revoked, expired or wrong (401). */
  public static final String TOKEN = "portal-token-refused";
  /** The portal refused this token for this call (403). */
  public static final String FORBIDDEN = "portal-forbidden";
  /** No such package now, or the licence or trial that downloads it has ended (404). */
  public static final String NOT_FOUND = "portal-not-found";
  /** The portal can't serve the catalog right now (503). */
  public static final String UNAVAILABLE = "portal-unavailable";
  /** Any other status. */
  public static final String OTHER = "portal-error";

  private record Known( String code, int status, String sentence ) {
  }

  private static final List<Known> KNOWN = List.of(
    new Known( TOKEN, 401, "the portal refused the link token (revoked, expired or wrong): link again with a new server"
      + " link token" ),
    new Known( FORBIDDEN, 403, "the portal refused this token" ),
    new Known( NOT_FOUND, 404, "the portal has no such package now, or the license or trial that downloads it has"
      + " ended" ),
    new Known( UNAVAILABLE, 503, "the portal can't serve the catalog right now" ) );

  private static final Pattern OTHER_STATUS = Pattern.compile( "^the portal answered HTTP (\\d{3})(?:: (.*))?$",
    Pattern.DOTALL );

  /** The refusal the message describes, or empty when it isn't one of the portal's answers. */
  public static Optional<PortalRefusal> of( String message ) {
    if ( message == null ) {
      return Optional.empty();
    }
    for ( Known k : KNOWN ) {
      if ( message.equals( k.sentence() ) ) {
        return Optional.of( new PortalRefusal( k.code(), k.status(), k.sentence(), null ) );
      }
      if ( message.startsWith( k.sentence() + ": " ) ) {
        return Optional.of( new PortalRefusal( k.code(), k.status(), k.sentence(),
          message.substring( k.sentence().length() + 2 ) ) );
      }
    }
    Matcher m = OTHER_STATUS.matcher( message );
    if ( m.matches() ) {
      int status = Integer.parseInt( m.group( 1 ) );
      return Optional.of( new PortalRefusal( OTHER, status, "the portal answered HTTP " + status, m.group( 2 ) ) );
    }
    return Optional.empty();
  }

  /**
   * The portal's own reason, for the person using the Plugins page, or {@code null}: only for a 403 (CWBA-1434), where
   * the reason is about their account (for example, no organisation yet). The 401, 404 and 503 texts stay in the log.
   * Kept to one line and {@link RefusalLog#TEXT_LIMIT} characters.
   */
  public String portalTextToShow() {
    boolean show = FORBIDDEN.equals( code ) && portalText != null && !portalText.isBlank();
    return show ? RefusalLog.safe( portalText ) : null;
  }

  /** The portal's own text, made safe for one log line, or {@code -}. */
  public String portalTextForLog() {
    return portalText == null ? "-" : RefusalLog.safe( portalText );
  }
}
