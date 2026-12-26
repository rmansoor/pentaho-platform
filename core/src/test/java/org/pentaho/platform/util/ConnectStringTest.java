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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Map;

/** The connect-string rules of {@link ConnectString} (CWBA-892). */
public class ConnectStringTest {

  private static String settings( ConnectString c ) {
    StringBuilder out = new StringBuilder();
    for ( Map.Entry<String, String> s : c ) {
      out.append( '[' ).append( s.getKey() ).append( '|' ).append( s.getValue() ).append( ']' );
    }
    return out.toString();
  }

  @Test
  public void readsNameValuePairs() {
    ConnectString c = ConnectString.parse( "Provider=mondrian;DataSource=SampleData" );
    assertEquals( "[Provider|mondrian][DataSource|SampleData]", settings( c ) );
    assertEquals( "SampleData", c.get( "datasource" ) );
    assertEquals( "SampleData", c.get( "DATASOURCE" ) );
    assertNull( c.get( "Catalog" ) );
    assertEquals( "x", c.get( "Catalog", "x" ) );
  }

  @Test
  public void trimsNamesAndUnquotedValues() {
    assertEquals( "[a|1][b|2]", settings( ConnectString.parse( "  a = 1 ;  b=  2  " ) ) );
  }

  @Test
  public void quotedValuesKeepSemicolonsAndDoubledQuotes() {
    assertEquals( "[Catalog|a;b]", settings( ConnectString.parse( "Catalog='a;b'" ) ) );
    assertEquals( "[s|it's]", settings( ConnectString.parse( "s='it''s'" ) ) );
    assertEquals( "[s|say \"hi\"]", settings( ConnectString.parse( "s=\"say \"\"hi\"\"\"" ) ) );
    assertEquals( "[s|a][t|b]", settings( ConnectString.parse( "s='a'  ;t=b" ) ) );
  }

  @Test
  public void aDoubledEqualsSignBelongsToTheName() {
    assertEquals( "[a=b|c]", settings( ConnectString.parse( "a==b=c" ) ) );
  }

  @Test
  public void emptyValuesAndTrailingSeparators() {
    assertEquals( "[a|][b|2]", settings( ConnectString.parse( "a=;b=2;" ) ) );
    assertEquals( "[a|1]", settings( ConnectString.parse( "a=1; " ) ) );
    assertEquals( "[a|]", settings( ConnectString.parse( "a=" ) ) );
    assertEquals( "", settings( ConnectString.parse( "" ) ) );
    assertEquals( "", settings( ConnectString.parse( null ) ) );
  }

  @Test
  public void aLaterSettingReplacesAnEarlierOneExceptProvider() {
    ConnectString c = ConnectString.parse( "Provider=mondrian;a=1;provider=other;A=2" );
    assertEquals( "[Provider|mondrian][a|2]", settings( c ) );
  }

  @Test
  public void putRemoveAndTheirAnswers() {
    ConnectString c = new ConnectString();
    assertNull( c.put( "DataSource", "x" ) );
    assertEquals( "x", c.put( "datasource", "y" ) );
    assertEquals( "[DataSource|y]", settings( c ) );
    assertTrue( c.remove( "DATASOURCE" ) );
    assertFalse( c.remove( "DataSource" ) );
    assertTrue( c.settings().isEmpty() );
  }

  @Test
  public void writesValuesWithSemicolonsQuoted() {
    ConnectString c = new ConnectString();
    c.put( "Provider", "mondrian" );
    c.put( "DataSource", "My;Source" );
    c.put( "Quote", "it's;here" );
    c.put( "Nothing", null );
    assertEquals( "Provider=mondrian; DataSource='My;Source'; Quote='it''s;here'; Nothing='null'", c.toString() );
    assertEquals( "[Provider|mondrian][DataSource|My;Source][Quote|it's;here][Nothing|null]",
      settings( ConnectString.parse( c.toString() ) ) );
  }

  @Test
  public void refusesBrokenQuotes() {
    assertThrows( IllegalArgumentException.class, () -> ConnectString.parse( "a='open" ) );
    assertThrows( IllegalArgumentException.class, () -> ConnectString.parse( "a='x'y;b=1" ) );
  }

  @Test
  public void theSettingsCannotBeChangedFromOutside() {
    List<Map.Entry<String, String>> s = ConnectString.parse( "a=1" ).settings();
    assertThrows( UnsupportedOperationException.class, () -> s.clear() );
  }
}
