/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified.jcr.backend.oak.migration;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What a migration found and did, by step; errors make the migration fail. */
public class MigrationReport {

  /** How many findings of one kind are listed; the rest are only counted. */
  static final int LISTED = 20;

  public enum Level { ERROR, WARNING, INFO }

  /** One kind of finding, with its count and the first {@value #LISTED} examples. */
  public static final class Finding {
    final Level level;
    final String step;
    final String what;
    int count;
    final List<String> examples = new ArrayList<>();

    Finding( Level level, String step, String what ) {
      this.level = level;
      this.step = step;
      this.what = what;
    }

    public int getCount() {
      return count;
    }

    public List<String> getExamples() {
      return examples;
    }
  }

  private final Map<String, Finding> findings = new LinkedHashMap<>();

  private final Map<String, Long> counts = new LinkedHashMap<>();

  public void add( Level level, String step, String what, String example ) {
    Finding f = findings.computeIfAbsent( step + "/" + what, k -> new Finding( level, step, what ) );
    f.count++;
    if ( example != null && f.examples.size() < LISTED ) {
      f.examples.add( example );
    }
  }

  public void count( String what, long n ) {
    counts.merge( what, n, Long::sum );
  }

  public long getCount( String what ) {
    return counts.getOrDefault( what, 0L );
  }

  public Finding get( String step, String what ) {
    return findings.get( step + "/" + what );
  }

  public boolean hasErrors() {
    return findings.values().stream().anyMatch( f -> f.level == Level.ERROR );
  }

  public void print( PrintStream out ) {
    counts.forEach( ( what, n ) -> out.println( "  " + what + ": " + n ) );
    for ( Finding f : findings.values() ) {
      out.println( f.level + " [" + f.step + "] " + f.what + ": " + f.count );
      for ( String e : f.examples ) {
        out.println( "    " + e );
      }
      if ( f.count > f.examples.size() && !f.examples.isEmpty() ) {
        out.println( "    ..." );
      }
    }
    out.println( hasErrors() ? "RESULT: errors (see above)" : "RESULT: ok" );
  }
}
