/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.pentaho.helix.plugins.Refusal;
import org.pentaho.helix.plugins.manifest.ManifestReader;
import org.pentaho.helix.plugins.pkg.PluginPackage;
import org.pentaho.helix.plugins.stage.StateFile;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginAudit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Every package the Plugin Manager refuses, on check, install, upgrade or from the portal (CWBA-1223):
 * <ul>
 *   <li>one audit line, {@code action=refuse-<what> plugin=<id> version=<v> user=<u> reason=<CODE>[,<CODE>]
 *   file="<name>" why="..."}; the file name, the id asked for and the messages are free text, so they are kept to one
 *   line and {@link #TEXT_LIMIT} characters ({@link #safe}) and quoted;</li>
 *   <li>one {@code refused} event in the Plugin Manager's history (state.json), which the Plugins page lists until
 *   an administrator clears the list ({@code refusals-cleared}).</li>
 * </ul>
 * Before this, a refused check left nothing behind, and the reason was only on the screen of whoever tried.
 */
public final class RefusalLog {

  static final String REFUSED = "refused";
  static final String CLEARED = "refusals-cleared";

  /** How many refusals the Plugins page lists at most. */
  public static final int RECENT = 20;

  /** A manifest is a few kilobytes; anything much larger is not read for a log line. */
  static final int MANIFEST_LIMIT = 256 * 1024;

  private static final Logger log = LoggerFactory.getLogger( RefusalLog.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Pattern VERSION = Pattern.compile( "^[0-9A-Za-z.+-]{1,64}$" );

  /** One refusal, as the Plugins page lists it. */
  public record Refused( String at, String what, String id, String version, String file, String user, String reasons,
                         String message ) {
  }

  private RefusalLog() {
  }

  /**
   * Logs the refusal and adds it to the history in {@code state}.
   *
   * @param what     check, install, upgrade or portal-install
   * @param upload   the package on disk, if it got that far; its manifest names the plugin and version when it can
   *                 be read
   * @param fallback what names the package otherwise: the uploaded file's name, or the plugin id asked for
   * @param state    the Plugin Manager's state.json; null to only log
   */
  public static void refused( String what, Path upload, String fallback, String user, List<Refusal> refusals,
                              Path state, Clock clock ) {
    String[] idAndVersion = idAndVersion( upload );
    // the file name (from the upload), the id asked for and the messages are free text: one line, bounded, quoted
    String file = fallback == null ? null : safe( fallback );
    String id = idAndVersion[ 0 ] != null ? idAndVersion[ 0 ] : file;
    String reasons = codes( refusals );
    String why = safe( why( refusals ) );
    user = user == null ? null : safe( user );
    PluginAudit.line( "refuse-" + what, id == null ? null : id.replace( ' ', '_' ), idAndVersion[ 1 ], user,
      "reason=" + reasons + " file=" + quoted( file ) + " why=" + quoted( why ) );
    if ( state == null ) {
      return;
    }
    Map<String, String> event = new LinkedHashMap<>();
    event.put( "at", Instant.now( clock ).toString() );
    event.put( "action", REFUSED );
    event.put( "what", what );
    event.put( "id", id );
    event.put( "version", idAndVersion[ 1 ] );
    event.put( "file", file );
    event.put( "by", user );
    event.put( "reasons", reasons );
    event.put( "message", why );
    try {
      new StateFile( state ).append( event );
    } catch ( IOException | RuntimeException e ) {
      log.warn( "Plugin Manager: the refusal of {} could not be recorded: {}", id, e.getMessage() );
    }
  }

  /** The refusals since the list was last cleared, newest first, at most {@link #RECENT}. */
  public static List<Refused> recent( Path state ) {
    List<Refused> out = new ArrayList<>();
    if ( state == null || !Files.isRegularFile( state ) ) {
      return out;
    }
    try {
      for ( JsonNode e : new StateFile( state ).read().path( "history" ) ) {
        String action = e.path( "action" ).asText( "" );
        if ( CLEARED.equals( action ) ) {
          out.clear();
        } else if ( REFUSED.equals( action ) ) {
          out.add( new Refused( text( e, "at" ), text( e, "what" ), text( e, "id" ), text( e, "version" ),
            text( e, "file" ), text( e, "by" ), text( e, "reasons" ), text( e, "message" ) ) );
        }
      }
    } catch ( IOException | RuntimeException e ) {
      log.warn( "Plugin Manager: {} can't be read: {}", state, e.getMessage() );
      return List.of();
    }
    Collections.reverse( out );
    return out.size() > RECENT ? List.copyOf( out.subList( 0, RECENT ) ) : out;
  }

  /** Clears the list of refusals (the events stay in the history). False when there was nothing to clear. */
  public static boolean clear( Path state, String user, Clock clock ) throws IOException {
    if ( recent( state ).isEmpty() ) {
      return false;
    }
    Map<String, String> event = new LinkedHashMap<>();
    event.put( "at", Instant.now( clock ).toString() );
    event.put( "action", CLEARED );
    event.put( "by", user );
    new StateFile( state ).append( event );
    return true;
  }

  /** At most this many characters of a free-text field, in the log line and in the history. */
  static final int TEXT_LIMIT = 256;

  /**
   * Free text made safe for one audit line and the history: every control character (ISO controls, line and
   * paragraph separators) becomes {@code _}, and the text is cut at {@link #TEXT_LIMIT} characters.
   */
  static String safe( String s ) {
    StringBuilder b = new StringBuilder( Math.min( s.length(), TEXT_LIMIT + 1 ) );
    for ( int i = 0; i < s.length() && b.length() < TEXT_LIMIT; i++ ) {
      char c = s.charAt( i );
      int type = Character.getType( c );
      boolean control = Character.isISOControl( c ) || type == Character.LINE_SEPARATOR
        || type == Character.PARAGRAPH_SEPARATOR || type == Character.FORMAT;
      b.append( control ? '_' : c );
    }
    if ( s.length() > TEXT_LIMIT ) {
      b.append( '\u2026' );
    }
    return b.toString();
  }

  /** {@code "text"}, with quotes and backslashes in it escaped; {@code -} for none. */
  static String quoted( String s ) {
    return s == null ? "-" : "\"" + s.replace( "\\", "\\\\" ).replace( "\"", "\\\"" ) + "\"";
  }

  static String codes( List<Refusal> refusals ) {
    String codes = ( refusals == null ? List.<Refusal>of() : refusals ).stream().map( r -> r.reason().name() )
      .distinct().collect( Collectors.joining( "," ) );
    return codes.isEmpty() ? "-" : codes;
  }

  static String why( List<Refusal> refusals ) {
    return ( refusals == null ? List.<Refusal>of() : refusals ).stream().map( Refusal::message )
      .collect( Collectors.joining( "; " ) );
  }

  /** The plugin id and version the package's manifest gives, each null when it can't be read or doesn't look right. */
  static String[] idAndVersion( Path upload ) {
    String[] none = { null, null };
    if ( upload == null || !Files.isRegularFile( upload ) ) {
      return none;
    }
    try ( ZipFile zip = new ZipFile( upload.toFile() ) ) {
      ZipEntry e = zip.getEntry( PluginPackage.MANIFEST );
      if ( e == null || e.isDirectory() ) {
        return none;
      }
      byte[] bytes;
      try ( InputStream in = zip.getInputStream( e ) ) {
        bytes = in.readNBytes( MANIFEST_LIMIT + 1 );
      }
      if ( bytes.length > MANIFEST_LIMIT ) {
        return none;
      }
      JsonNode m = JSON.readTree( bytes );
      String id = m.path( "id" ).asText( null );
      String version = m.path( "version" ).asText( null );
      return new String[] {
        id != null && ManifestReader.PLUGIN_ID.matcher( id ).matches() ? id : null,
        version != null && VERSION.matcher( version ).matches() ? version : null };
    } catch ( IOException | RuntimeException e ) {
      return none; // not a zip, or no readable manifest: the file name says which package it was
    }
  }

  private static String text( JsonNode e, String field ) {
    return e.path( field ).isTextual() ? e.path( field ).asText() : null;
  }
}
