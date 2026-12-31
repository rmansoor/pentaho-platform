/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.importexport;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.ThreadContext;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.message.SimpleMessage;
import org.apache.logging.log4j.util.SortedArrayStringMap;
import org.junit.After;
import org.junit.Test;
import org.slf4j.MDC;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The import log goes back to whoever uploaded, and the console shows it. It names the file, the level and the outcome
 * in words for that person; internal details (diagnostic context, exception classes, stack traces) stay in the server
 * log.
 */
public class RepositoryImportHTMLLayoutTest {

  private static final String CONTEXT_VALUE = "internal-context-value";

  @After
  public void clearContext() {
    MDC.clear();
    ThreadContext.clearAll();
  }

  @Test
  public void anImportLogShowsTheFileAndOutcomeButNoContextOrStackTrace() {
    MDC.put( "contextKey", CONTEXT_VALUE );
    MDC.put( "otherKey", "other-context-value" );
    ThreadContext.push( "an-ndc-entry" );

    ByteArrayOutputStream output = new ByteArrayOutputStream();
    Log4JRepositoryImportLog importLog = new Log4JRepositoryImportLog( output, "/public", Level.INFO );
    importLog.setCurrentFilePath( "/public/lc/report.ktr" );
    importLog.getLogger().info( "Imported" );
    importLog.setCurrentFilePath( "/public/lc/mongodb.ktr" );
    Exception refusal = new IllegalStateException( "Could not import: this file uses the MongoDB steps MongoDbInput" );
    importLog.getLogger().error( refusal.getMessage(), refusal );
    importLog.endJob();

    String log = new String( output.toByteArray(), StandardCharsets.UTF_8 );
    assertTrue( log, log.contains( "<td title=\"importFile\">/public/lc/mongodb.ktr</td>" ) );
    assertTrue( log, log.contains( "Could not import: this file uses the MongoDB steps MongoDbInput" ) );
    assertTrue( log, log.contains( "Imported" ) );
    assertFalse( log, log.contains( CONTEXT_VALUE ) );
    assertFalse( log, log.contains( "other-context-value" ) );
    assertFalse( log, log.contains( "MDC:" ) );
    assertFalse( log, log.contains( "NDC:" ) );
    assertFalse( log, log.contains( "an-ndc-entry" ) );
    assertFalse( log, log.contains( "IllegalStateException" ) );
    assertFalse( log, log.contains( "at org." ) );
    assertFalse( log, log.contains( getClass().getName() ) );
  }

  @Test
  public void anExceptionWhoseMessageTheLineDoesntSayIsGivenAsAReasonWithoutItsClassOrTrace() {
    SortedArrayStringMap context = new SortedArrayStringMap();
    context.putValue( "contextKey", CONTEXT_VALUE );
    LogEvent event = Log4jLogEvent.newBuilder()
      .setLevel( Level.ERROR )
      .setMessage( new SimpleMessage( "The file could not be imported." ) )
      .setThrown( new RuntimeException( "Unknown step <b>MongoDbInput</b>", new Error( "inner" ) ) )
      .setContextData( context )
      .build();

    String row = new RepositoryImportHTMLLayout( Level.INFO ).format( event );

    assertTrue( row, row.contains( "The file could not be imported." ) );
    assertTrue( row, row.contains( "Unknown step &lt;b&gt;MongoDbInput&lt;/b&gt;" ) );
    assertFalse( row, row.contains( CONTEXT_VALUE ) );
    assertFalse( row, row.contains( "RuntimeException" ) );
    assertFalse( row, row.contains( "inner" ) );
    assertFalse( row, row.contains( "at org." ) );
  }

  @Test
  public void noReasonRowWhenThereIsNothingToAdd() {
    LogEvent sameMessage = Log4jLogEvent.newBuilder().setLevel( Level.ERROR )
      .setMessage( new SimpleMessage( "boom" ) ).setThrown( new RuntimeException( "boom" ) ).build();
    LogEvent noMessage = Log4jLogEvent.newBuilder().setLevel( Level.ERROR )
      .setMessage( new SimpleMessage( "failed" ) ).setThrown( new NullPointerException() ).build();
    LogEvent noThrown = Log4jLogEvent.newBuilder().setLevel( Level.INFO )
      .setMessage( new SimpleMessage( "ok" ) ).build();

    assertNull( RepositoryImportHTMLLayout.reasonOf( sameMessage ) );
    assertNull( RepositoryImportHTMLLayout.reasonOf( noMessage ) );
    assertNull( RepositoryImportHTMLLayout.reasonOf( noThrown ) );
    assertEquals( 1, count( new RepositoryImportHTMLLayout( Level.INFO ).format( sameMessage ), "<tr" ) );
  }

  private static int count( String text, String value ) {
    return ( text.length() - text.replace( value, "" ).length() ) / value.length();
  }
}
