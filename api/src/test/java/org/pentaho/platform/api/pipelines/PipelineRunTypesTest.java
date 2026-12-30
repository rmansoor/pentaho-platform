/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.pipelines;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The value types of {@link IPipelineRunService} and {@link IPipelineRunTokens}: what they promise callers. */
class PipelineRunTypesTest {

  @Test
  void aFilesKindComesFromItsName() {
    assertEquals( PipelineKind.TRANSFORMATION, PipelineRunRequest.ofFile( "/home/a/load.ktr", PipelineRunOrigin.RUN_NOW ).build().kind() );
    assertEquals( PipelineKind.JOB, PipelineRunRequest.ofFile( "/home/a/Load.KJB", PipelineRunOrigin.RUN_NOW ).build().kind() );
    for ( String bad : List.of( "load.ktr", "/home/a/report.prpt", "http://example.com/load.ktr", "" ) ) {
      assertThrows( IllegalArgumentException.class, () -> PipelineRunRequest.ofFile( bad, PipelineRunOrigin.RUN_NOW ), bad );
    }
  }

  @Test
  void aPlainRequestIsAFullRunOnceWithTheServersLimits() {
    PipelineRunRequest r = PipelineRunRequest.ofFile( "/home/a/load.ktr", PipelineRunOrigin.SCHEDULE ).build();
    assertFalse( r.isPreview() );
    assertNull( r.content() );
    assertEquals( 1, r.attempts() );
    assertEquals( "Basic", r.logLevel() );
    assertNull( r.waitLimit() );
    assertNull( r.runLimit() );
    assertNull( r.endListener() );
    assertTrue( r.parameters().isEmpty() && r.variables().isEmpty() && r.arguments().isEmpty() && r.endContext().isEmpty() );
  }

  @Test
  void aRequestKeepsItsOwnCopies() {
    Map<String, String> parameters = new HashMap<>( Map.of( "DAY", "1" ) );
    List<String> arguments = new ArrayList<>( List.of( "x" ) );
    Map<String, String> context = new HashMap<>( Map.of( "job", "7" ) );
    PipelineRunRequest r = PipelineRunRequest.ofFile( "/a.ktr", PipelineRunOrigin.SCHEDULE ).parameters( parameters ).arguments( arguments )
      .onEnd( "schedules", context ).build();
    parameters.put( "DAY", "2" );
    arguments.clear();
    context.clear();
    assertEquals( Map.of( "DAY", "1" ), r.parameters() );
    assertEquals( List.of( "x" ), r.arguments() );
    assertEquals( Map.of( "job", "7" ), r.endContext() );
    assertThrows( UnsupportedOperationException.class, () -> r.parameters().clear() );
  }

  @Test
  void printingARequestShowsNoValuesAndNoContent() {
    String text = PipelineRunRequest.ofContent( PipelineKind.TRANSFORMATION, "<transformation>content-x</transformation>", "/a.ktr",
      PipelineRunOrigin.DESIGNER ).parameters( Map.of( "P", "value-p" ) ).variables( Map.of( "V", "value-v" ) )
      .arguments( List.of( "value-a" ) ).onEnd( "l", Map.of( "c", "value-c" ) ).build().toString();
    for ( String hidden : List.of( "content-x", "value-p", "value-v", "value-a", "value-c" ) ) {
      assertFalse( text.contains( hidden ), text );
    }
    assertTrue( text.contains( "/a.ktr" ), text );
  }

  @Test
  void senselessLimitsAreRefused() {
    PipelineRunRequest.Builder b = PipelineRunRequest.ofFile( "/a.ktr", PipelineRunOrigin.API );
    assertThrows( IllegalArgumentException.class, () -> b.waitLimit( Duration.ZERO ) );
    assertThrows( IllegalArgumentException.class, () -> b.runLimit( Duration.ofSeconds( -1 ) ) );
    assertThrows( IllegalArgumentException.class, () -> b.attempts( 0 ) );
    assertThrows( IllegalArgumentException.class, () -> b.preview( "Out", 0 ) );
    assertNull( b.waitLimit( null ).build().waitLimit() );
  }

  @Test
  void skippingNeedsAnIdToCompare() {
    PipelineRunRequest.Builder b = PipelineRunRequest.ofFile( "/a.ktr", PipelineRunOrigin.SCHEDULE );
    assertFalse( b.build().skipIfUnfinished() );
    assertThrows( IllegalArgumentException.class, () -> b.skipIfUnfinished().build() );
    assertTrue( b.startedBy( "job-7", "Nightly" ).build().skipIfUnfinished() );
  }

  @Test
  void onlyAJobStartsAtAnEntry() {
    assertEquals( "Load", PipelineRunRequest.ofFile( "/a.kjb", PipelineRunOrigin.SPOON ).startEntry( "Load" ).build().startEntry() );
    PipelineRunRequest.Builder t = PipelineRunRequest.ofFile( "/a.ktr", PipelineRunOrigin.SPOON );
    assertThrows( IllegalArgumentException.class, () -> t.startEntry( "Load" ) );
    assertNull( t.startEntry( null ).build().startEntry() );
  }

  @Test
  void theFinalStatesAreTheseAndOnlyOneIsASuccess() {
    Set<PipelineRunState> ended = EnumSet.noneOf( PipelineRunState.class );
    for ( PipelineRunState s : PipelineRunState.values() ) {
      if ( s.hasEnded() ) {
        ended.add( s );
      }
      assertEquals( s == PipelineRunState.FINISHED, run( s ).succeeded(), s.name() );
    }
    assertEquals( EnumSet.of( PipelineRunState.FINISHED, PipelineRunState.FAILED, PipelineRunState.STOPPED, PipelineRunState.LOST,
      PipelineRunState.EXPIRED ), ended );
  }

  @Test
  void aRefusalCarriesItsKind() {
    assertEquals( PipelineRunRefused.Kind.INVALID, new PipelineRunRefused( PipelineRunRefused.Kind.INVALID, "x" ).getKind() );
  }

  private static PipelineRun run( PipelineRunState s ) {
    return new PipelineRun( "r1", PipelineKind.JOB, "/a.kjb", "a", "suzy", PipelineRunOrigin.API, null, s, null, null, 0, null, null,
      Instant.EPOCH, null, null );
  }

  @Test
  void aRunWithoutAnEstimateIsAsBefore() {
    assertNull( run( PipelineRunState.WAITING ).estimate() );
  }

  @Test
  void anEstimateIsNeverNegativeAndMayBeEmpty() {
    assertThrows( IllegalArgumentException.class, () -> new PipelineRunEstimate( -1L, null, 0, null, null, 0 ) );
    assertThrows( IllegalArgumentException.class, () -> new PipelineRunEstimate( null, null, 0, null, null, -1 ) );
    assertTrue( new PipelineRunEstimate( null, null, 0, null, null, 2 ).isEmpty() );
    assertFalse( new PipelineRunEstimate( null, null, 0, 0L, 60_000L, 0 ).isEmpty() );
  }
}
