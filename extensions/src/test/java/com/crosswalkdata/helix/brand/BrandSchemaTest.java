/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** The server's own reading of brand-pack-v1.schema.json answers as a full JSON Schema validator does (CWBA-1480). */
public class BrandSchemaTest {

  static final ObjectMapper JSON = new ObjectMapper();

  @Test
  public void samplesAndTheSmallestPackFit() throws Exception {
    BrandContractTest.load();
    for ( String s : BrandContractTest.SAMPLE_NAMES ) {
      assertEquals( s, List.of(), BrandSchema.get().validate( BrandContractTest.sample( s ) ) );
    }
    assertEquals( List.of(), BrandSchema.get().validate( JSON.readTree( "{\"schema\":1}" ) ) );
  }

  @Test
  public void refusesWhatTheFullValidatorRefuses() throws Exception {
    BrandContractTest.load();
    JsonNode good = BrandContractTest.sample( "acme-analytics" );
    for ( Map.Entry<String, String> c : BrandContractTest.badCases().entrySet() ) {
      JsonNode bad = BrandContractTest.apply( good.deepCopy(), c.getValue() );
      assertFalse( c.getKey() + ": the full validator refuses it", BrandContractTest.validate( bad ).isEmpty() );
      List<BrandProblem> mine = BrandSchema.get().validate( bad );
      assertFalse( c.getKey() + ": refused here too", mine.isEmpty() );
      for ( BrandProblem p : mine ) {
        assertEquals( "SCHEMA", p.rule() );
      }
    }
  }

  @Test
  public void namesTheField() throws Exception {
    JsonNode bad = JSON.readTree( "{\"schema\":1,\"colors\":{\"light\":{\"accent\":\"#123456\",\"fg\":\"red\"}},"
      + "\"links\":{\"help\":\"http://x.example\"},\"nope\":1}" );
    List<String> fields = BrandSchema.get().validate( bad ).stream().map( BrandProblem::field ).toList();
    assertTrue( fields.toString(), fields.contains( "colors.light.fg" ) );
    assertTrue( fields.toString(), fields.contains( "links.help" ) );
    assertTrue( fields.toString(), fields.contains( "nope" ) );
  }

  @Test
  public void aNonObjectIsRefused() throws Exception {
    assertFalse( BrandSchema.get().validate( JSON.readTree( "[1]" ) ).isEmpty() );
    assertFalse( BrandSchema.get().validate( JSON.readTree( "\"x\"" ) ).isEmpty() );
  }

  @Test
  public void aSchemaWithAnUnknownKeywordIsRefusedWhenLoaded() throws Exception {
    try {
      new BrandSchema( JSON.readTree( "{\"type\":\"object\",\"properties\":{\"a\":{\"format\":\"uri\"}}}" ) );
      fail();
    } catch ( IllegalStateException expected ) {
      assertTrue( expected.getMessage().contains( "format" ) );
    }
  }

  @Test
  public void lengthsCountCharactersNotBytes() throws Exception {
    String name = "\u00c4".repeat( 60 );   // 60 characters, 120 bytes
    assertEquals( List.of(), BrandSchema.get().validate( JSON.readTree( "{\"schema\":1,\"name\":\"" + name + "\"}" ) ) );
  }
}
