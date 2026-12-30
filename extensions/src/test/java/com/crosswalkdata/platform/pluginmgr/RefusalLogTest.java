/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.pentaho.helix.plugins.Refusal;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginAudit;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWBA-1223: refused packages are logged and listed until cleared. */
public class RefusalLogTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static final List<Refusal> TOO_NEW =
    List.of( new Refusal( Refusal.Reason.HELIX_VERSION, "needs Helix >=9.0.0" ) );

  private Path zip( String name, String manifest ) throws IOException {
    Path p = tmp.getRoot().toPath().resolve( name );
    try ( OutputStream out = Files.newOutputStream( p ); ZipOutputStream zip = new ZipOutputStream( out ) ) {
      zip.putNextEntry( new ZipEntry( "helix-plugin.json" ) );
      zip.write( manifest.getBytes( StandardCharsets.UTF_8 ) );
      zip.closeEntry();
    }
    return p;
  }

  private static Clock at( int second ) {
    return Clock.fixed( Instant.parse( "2026-12-28T12:00:00Z" ).plusSeconds( second ), ZoneOffset.UTC );
  }

  /** The audit lines {@code body} writes, as formatted, one entry per log event. */
  private static List<String> auditLines( ThrowingRunnable body ) throws Exception {
    List<String> lines = new ArrayList<>();
    LoggerContext ctx = (LoggerContext) LogManager.getContext( false );
    LoggerConfig lc = ctx.getConfiguration().getLoggerConfig( PluginAudit.LOGGER );
    Level level = lc.getLevel();
    AbstractAppender appender = new AbstractAppender( "CWBA-1223-forge", null, null, true, Property.EMPTY_ARRAY ) {
      @Override
      public void append( LogEvent event ) {
        if ( PluginAudit.LOGGER.equals( event.getLoggerName() ) ) {
          lines.add( event.getMessage().getFormattedMessage() );
        }
      }
    };
    appender.start();
    lc.addAppender( appender, Level.INFO, null );
    lc.setLevel( Level.INFO );
    ctx.updateLoggers();
    try {
      body.run();
    } finally {
      lc.removeAppender( appender.getName() );
      lc.setLevel( level );
      ctx.updateLoggers();
      appender.stop();
    }
    return lines;
  }

  private interface ThrowingRunnable {
    void run() throws Exception;
  }

  @Test
  public void aFileNameWithLineBreaksCannotForgeAuditLines() throws Exception {
    Path state = tmp.getRoot().toPath().resolve( "state.json" );
    String evil = "evil.hpk\nINFO action=install plugin=x\r\n\u2028\u0085\t\"quoted\" \\end";
    List<Refusal> evilWhy = List.of( new Refusal( Refusal.Reason.HELIX_VERSION, "bad\nINFO action=remove plugin=y" ) );
    List<String> lines = auditLines( () -> RefusalLog.refused( "install", null, evil, "ad\nmin", evilWhy, state, at( 1 ) ) );

    assertEquals( lines.toString(), 1, lines.size() );
    String line = lines.get( 0 );
    for ( char c : line.toCharArray() ) {
      assertFalse( "control character " + (int) c + " in " + line, Character.isISOControl( c )
        || Character.getType( c ) == Character.LINE_SEPARATOR );
    }
    assertTrue( line, line.startsWith( "action=refuse-install plugin=evil.hpk_INFO_action=install_plugin=x" ) );
    assertTrue( line, line.contains( " user=ad_min " ) );
    // the file name and the message are quoted, with their own quotes and backslashes escaped
    assertTrue( line, line.contains( " file=\"evil.hpk_INFO action=install plugin=x_____\\\"quoted\\\" \\\\end\" " ) );
    assertTrue( line, line.endsWith( " why=\"bad_INFO action=remove plugin=y\"" ) );

    // what the Plugins page lists is cleaned the same way
    RefusalLog.Refused listed = RefusalLog.recent( state ).get( 0 );
    assertEquals( "evil.hpk_INFO action=install plugin=x_____\"quoted\" \\end", listed.file() );
    assertEquals( "bad_INFO action=remove plugin=y", listed.message() );
    assertEquals( "ad_min", listed.user() );
  }

  @Test
  public void freeTextIsCutToTheLimit() throws Exception {
    Path state = tmp.getRoot().toPath().resolve( "state.json" );
    String longName = "a".repeat( 10_000 ) + ".hpk";
    List<Refusal> longWhy = List.of( new Refusal( Refusal.Reason.HELIX_VERSION, "b".repeat( 10_000 ) ) );
    List<String> lines = auditLines( () -> RefusalLog.refused( "check", null, longName, "admin", longWhy, state, at( 2 ) ) );
    assertEquals( 1, lines.size() );
    assertTrue( "line of " + lines.get( 0 ).length(), lines.get( 0 ).length() < 4 * RefusalLog.TEXT_LIMIT );
    RefusalLog.Refused listed = RefusalLog.recent( state ).get( 0 );
    assertEquals( RefusalLog.TEXT_LIMIT + 1, listed.file().length() );
    assertTrue( listed.file().endsWith( "\u2026" ) );
    assertEquals( RefusalLog.TEXT_LIMIT + 1, listed.message().length() );
  }

  @Test
  public void theManifestNamesThePackageWhenItLooksRight() throws Exception {
    assertArrayEquals( new String[] { "connector-duckdb", "2.0.0" },
      RefusalLog.idAndVersion( zip( "a.hpk", "{\"id\":\"connector-duckdb\",\"version\":\"2.0.0\"}" ) ) );
    // anything that isn't a plugin id or a version is not written to the log
    assertArrayEquals( new String[] { null, null },
      RefusalLog.idAndVersion( zip( "b.hpk", "{\"id\":\"../../etc x\",\"version\":\"1 0\\n\"}" ) ) );
    assertArrayEquals( new String[] { null, null }, RefusalLog.idAndVersion( zip( "c.hpk", "not json" ) ) );
    Path notZip = tmp.newFile( "d.hpk" ).toPath();
    Files.writeString( notZip, "not a zip" );
    assertArrayEquals( new String[] { null, null }, RefusalLog.idAndVersion( notZip ) );
    assertArrayEquals( new String[] { null, null }, RefusalLog.idAndVersion( null ) );
  }

  @Test
  public void aManifestLargerThanTheLimitIsNotRead() throws Exception {
    String big = "{\"id\":\"big\",\"version\":\"1.0.0\",\"pad\":\"" + "x".repeat( RefusalLog.MANIFEST_LIMIT ) + "\"}";
    assertArrayEquals( new String[] { null, null }, RefusalLog.idAndVersion( zip( "big.hpk", big ) ) );
  }

  @Test
  public void theListKeepsTheNewestTwentyUntilItIsCleared() throws Exception {
    Path state = tmp.getRoot().toPath().resolve( ".plugin-manager/state.json" );
    Files.createDirectories( state.getParent() );
    assertTrue( RefusalLog.recent( state ).isEmpty() );
    assertFalse( "nothing to clear", RefusalLog.clear( state, "admin", at( 0 ) ) );

    for ( int i = 0; i < RefusalLog.RECENT + 5; i++ ) {
      RefusalLog.refused( "install", null, "p" + i + ".hpk", "admin", TOO_NEW, state, at( i ) );
    }
    List<RefusalLog.Refused> recent = RefusalLog.recent( state );
    assertEquals( RefusalLog.RECENT, recent.size() );
    RefusalLog.Refused newest = recent.get( 0 );
    assertEquals( "p24.hpk", newest.id() );
    assertEquals( "HELIX_VERSION", newest.reasons() );
    assertEquals( "needs Helix >=9.0.0", newest.message() );
    assertEquals( "install", newest.what() );

    assertTrue( RefusalLog.clear( state, "admin", at( 100 ) ) );
    assertTrue( RefusalLog.recent( state ).isEmpty() );
    RefusalLog.refused( "check", null, "after.hpk", "admin", TOO_NEW, state, at( 101 ) );
    assertEquals( "only what came after the clearing", 1, RefusalLog.recent( state ).size() );
  }

  @Test
  public void reasonCodesAndMessagesForTheLogLine() {
    List<Refusal> two = List.of( new Refusal( Refusal.Reason.UNSIGNED, "not signed" ),
      new Refusal( Refusal.Reason.HELIX_VERSION, "too new" ), new Refusal( Refusal.Reason.UNSIGNED, "again" ) );
    assertEquals( "UNSIGNED,HELIX_VERSION", RefusalLog.codes( two ) );
    assertEquals( "not signed; too new; again", RefusalLog.why( two ) );
    assertEquals( "-", RefusalLog.codes( List.of() ) );
  }
}
