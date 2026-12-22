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

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.stage.Layout;
import org.pentaho.helix.plugins.stage.Stager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The sign-in safety rule (CWBA-562): a plugin that takes part in signing in (manifest {@code "safety": ["sign-in"]},
 * e.g. helix-sso) is disabled, removed, upgraded or rolled back only after a local administrator has been shown to
 * sign in without it. That check hands out a ticket: one use, for the user who ran it, for {@link #TICKET_LIFE}.
 * Failed checks are limited per user, so the check can't be used to guess passwords.
 */
public final class SignInSafety {

  /** Plugins that take part in signing in even when their folder carries no manifest (pre-installed copies). */
  static final Set<String> KNOWN_SIGN_IN_PLUGINS = Set.of( "helix-sso" );

  public static final Duration TICKET_LIFE = Duration.ofMinutes( 10 );
  public static final int MAX_FAILURES = 5;
  public static final Duration FAILURE_WINDOW = Duration.ofMinutes( 15 );

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Map<String, Ticket> TICKETS = new ConcurrentHashMap<>();
  private static final Map<String, Deque<Instant>> FAILURES = new ConcurrentHashMap<>();

  private record Ticket( String user, Instant expires ) {
  }

  private SignInSafety() {
  }

  /** True when the rule holds for this installed plugin. */
  public static boolean appliesTo( Path system, String id ) {
    try {
      Optional<Manifest> m = new Stager( Layout.server( system ), Clock.systemUTC() ).installed( id );
      if ( m.isPresent() ) {
        return m.get().takesPartInSignIn();
      }
    } catch ( RuntimeException e ) {
      // an unreadable manifest: fall back to the known names, and fail closed for them
    }
    return KNOWN_SIGN_IN_PLUGINS.contains( id ) && Files.isDirectory( system.resolve( id ) );
  }

  /** True for a package that takes part in signing in. */
  public static boolean appliesTo( Manifest m ) {
    return m.takesPartInSignIn() || KNOWN_SIGN_IN_PLUGINS.contains( m.id() );
  }

  public static String explain( String id, String what ) {
    return id + " takes part in signing in. Before it is " + what + ", show that a local administrator can sign in "
      + "without it: run the local administrator check, then repeat this with its ticket.";
  }

  /** @return true when this user has had too many failed checks lately */
  public static boolean lockedOut( String user, Clock clock ) {
    Deque<Instant> recent = FAILURES.get( key( user ) );
    if ( recent == null ) {
      return false;
    }
    synchronized ( recent ) {
      Instant since = Instant.now( clock ).minus( FAILURE_WINDOW );
      while ( !recent.isEmpty() && recent.peekFirst().isBefore( since ) ) {
        recent.pollFirst();
      }
      return recent.size() >= MAX_FAILURES;
    }
  }

  public static void failed( String user, Clock clock ) {
    Deque<Instant> recent = FAILURES.computeIfAbsent( key( user ), k -> new ArrayDeque<>() );
    synchronized ( recent ) {
      recent.addLast( Instant.now( clock ) );
    }
  }

  /** After a passed check: a ticket for {@code user}. */
  public static String issue( String user, Clock clock ) {
    FAILURES.remove( key( user ) );
    byte[] b = new byte[ 24 ];
    RANDOM.nextBytes( b );
    String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString( b );
    Instant now = Instant.now( clock );
    TICKETS.values().removeIf( t -> t.expires().isBefore( now ) );
    TICKETS.put( ticket, new Ticket( key( user ), now.plus( TICKET_LIFE ) ) );
    return ticket;
  }

  /** Uses up the ticket. @return true when it was issued to {@code user} and is still good */
  public static boolean redeem( String ticket, String user, Clock clock ) {
    if ( ticket == null || ticket.isBlank() ) {
      return false;
    }
    Ticket t = TICKETS.remove( ticket );
    return t != null && t.user().equals( key( user ) ) && Instant.now( clock ).isBefore( t.expires() );
  }

  private static String key( String user ) {
    return String.valueOf( user );
  }

  /** For tests. */
  static void reset() {
    TICKETS.clear();
    FAILURES.clear();
  }
}
