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

package org.pentaho.platform.util;

import static org.junit.Assert.assertEquals;

import mondrian.olap.Util;
import mondrian.util.Pair;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * {@link ConnectString} reads and writes connect strings exactly as the Analysis engine does (CWBA-892): the same
 * settings, values, failures and written form as {@code mondrian.olap.Util} for a list of known strings and for
 * random ones. This test lives here because the engine is on this module's test class path, not core's.
 */
public class ConnectStringMatchesTheEngineTest {

  private static final String[] KNOWN = {
    "", "Provider=mondrian;DataSource=SampleData", "  a = 1 ;  b=  2  ", "Catalog='a;b'", "s='it''s'",
    "s=\"say \"\"hi\"\"\"", "s='a'  ;t=b", "a==b=c", "a=;b=2;", "a=1; ", "a=", "Provider=mondrian;a=1;provider=x;A=2",
    "a='open", "a='x'y;b=1", "a=;;c=d", ";a=1", "=x", " ", "a", "a ", "a=b=c", "Jdbc='jdbc:h2:mem:x;MODE=MySQL'",
    "DataSource=\"a;b\";Catalog=mondrian:/x", "x='';y=\"\"", "a='b''", "a=\"", "Locale=en_US; DynamicSchemaProcessor=x.Y",
    "a = 'q' ", "k=v;k2", "  ;a=1", "==", "a===b", "a====b=c", "Provider=Mondrian;DataSource=&quot;x&quot;",
  };

  /** What a parse gives, written so two parsers can be compared: the settings, or the failure's message. */
  private static String engine( String text ) {
    try {
      StringBuilder out = new StringBuilder();
      for ( Pair<String, String> p : Util.parseConnectString( text ) ) {
        out.append( '[' ).append( p.left ).append( '|' ).append( p.right ).append( ']' );
      }
      return out + " => " + Util.parseConnectString( text );
    } catch ( RuntimeException e ) {
      return "error: " + e.getMessage();
    }
  }

  private static String ours( String text ) {
    try {
      StringBuilder out = new StringBuilder();
      ConnectString c = ConnectString.parse( text );
      for ( Map.Entry<String, String> s : c ) {
        out.append( '[' ).append( s.getKey() ).append( '|' ).append( s.getValue() ).append( ']' );
      }
      return out + " => " + c;
    } catch ( RuntimeException e ) {
      return "error: " + e.getMessage();
    }
  }

  @Test
  public void knownStringsReadAndWriteAsTheEngineDoes() {
    for ( String s : KNOWN ) {
      assertEquals( "for <" + s + ">", engine( s ), ours( s ) );
    }
  }

  @Test
  public void randomStringsReadAndWriteAsTheEngineDoes() {
    char[] alphabet = { 'a', 'b', '=', ';', ' ', '\'', '"', 'x' };
    Random random = new Random( 892 );
    List<String> differ = new ArrayList<>();
    for ( int n = 0; n < 20000; n++ ) {
      StringBuilder s = new StringBuilder();
      for ( int i = random.nextInt( 14 ); i > 0; i-- ) {
        s.append( alphabet[ random.nextInt( alphabet.length ) ] );
      }
      String text = s.toString();
      if ( !engine( text ).equals( ours( text ) ) ) {
        differ.add( "<" + text + "> engine " + engine( text ) + " ours " + ours( text ) );
      }
    }
    assertEquals( "strings read differently: " + differ.subList( 0, Math.min( 5, differ.size() ) ), 0, differ.size() );
  }

  @Test
  public void putReplacesAsTheEngineDoes() {
    Util.PropertyList theirs = new Util.PropertyList();
    ConnectString mine = new ConnectString();
    String[][] puts = { { "Provider", "mondrian" }, { "provider", "x" }, { "a", "1" }, { "A", "2" }, { "b", "x;y" },
      { "c", null }, { "d", "'q;" } };
    for ( String[] p : puts ) {
      assertEquals( theirs.put( p[0], p[1] ), mine.put( p[0], p[1] ) );
    }
    assertEquals( theirs.toString(), mine.toString() );
  }
}
