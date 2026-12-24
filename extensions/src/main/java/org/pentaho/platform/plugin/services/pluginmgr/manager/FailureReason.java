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

import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Why a plugin did not load, told apart from the platform's load message (CWBA-843), so the Plugins page can say it
 * plainly. The raw message stays as {@link #details()} for support, with the server's system path shortened.
 *
 * @param code    {@code class-missing}, {@code plugin-xml}, {@code not-registered}, {@code other} or {@code unknown}
 * @param subject the missing class, or the cause's message; null when there is none
 * @param details the platform's message with the path shortened, or null when the last load said nothing about it
 */
public record FailureReason( String code, String subject, String details ) {

  public static final String CLASS_MISSING = "class-missing";
  public static final String PLUGIN_XML = "plugin-xml";
  public static final String NOT_REGISTERED = "not-registered";
  public static final String OTHER = "other";
  public static final String UNKNOWN = "unknown";

  /** What the page showed before CWBA-843 when no message names the plugin; still the details for an older page. */
  static final String NO_MESSAGE = "The plugin did not load. The server log from the last start says why.";

  static final int MAX_SUBJECT = 300;

  private static final Pattern CLASS = Pattern.compile(
    "(?:ClassNotFoundException|NoClassDefFoundError)(?::\\s*|\\s+)(?:Could not initialize class\\s+)?([\\w$./]+)" );
  private static final Pattern CAUSE = Pattern.compile( "\\(caused by ([^)]*)\\)\\s*$" );
  private static final Pattern SYSTEM = Pattern.compile( "\\S*[/\\\\]pentaho-solutions[/\\\\]system(?=[/\\\\]|\\s|$)" );

  /** The reason for a plugin with no load message about it. */
  static FailureReason none() {
    return new FailureReason( UNKNOWN, null, NO_MESSAGE );
  }

  /** Tells the reason apart from the load message {@code raw}; {@code system} is the server's system folder. */
  static FailureReason of( String raw, Path system ) {
    if ( raw == null ) {
      return none();
    }
    String details = shorten( raw, system );
    Matcher cls = CLASS.matcher( details );
    if ( cls.find() ) {
      return new FailureReason( CLASS_MISSING, cls.group( 1 ).replace( '/', '.' ), details );
    }
    Matcher cause = CAUSE.matcher( details );
    String subject = cause.find() ? cap( cause.group( 1 ).trim() ) : null;
    if ( details.contains( "SystemPathXmlPluginProvider.ERROR_0001" ) ) {
      return new FailureReason( PLUGIN_XML, subject, details );
    }
    if ( details.contains( "PluginManager.ERROR_0011" ) ) {
      return new FailureReason( NOT_REGISTERED, subject, details );
    }
    return new FailureReason( OTHER, subject, details );
  }

  /** The server's system folder written as {@code system}: the install folder is no business of the page. */
  static String shorten( String message, Path system ) {
    String out = message;
    if ( system != null ) {
      out = out.replace( system.toAbsolutePath().normalize().toString(), "system" );
    }
    return SYSTEM.matcher( out ).replaceAll( "system" );
  }

  static String cap( String s ) {
    return s.length() <= MAX_SUBJECT ? s : s.substring( 0, MAX_SUBJECT ) + "…";
  }

  /** {@code message} with the root cause of {@code t} added, so the reason can be told apart (CWBA-843). */
  public static String withCause( String message, Throwable t ) {
    Throwable root = t;
    while ( root != null && root.getCause() != null && root.getCause() != root ) {
      root = root.getCause();
    }
    if ( root == null ) {
      return message;
    }
    String text = root.getMessage() == null ? root.getClass().getName()
      : root.getClass().getName() + ": " + root.getMessage().replace( '\n', ' ' ).replace( '(', '[' ).replace( ')', ']' );
    return message + " (caused by " + cap( text ) + ")";
  }
}
