/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/** Links (CWBA-1481): https with a host and no user name, or a path on this server. */
public class BrandUrlsTest {

  @Test
  public void httpsAndServerPathsPass() {
    for ( String ok : List.of( "https://docs.acme.example", "https://docs.acme.example:8443/a/b?c=d#e",
      "/pentaho/helix/#/browse", "/pentaho/api/x?y=z" ) ) {
      assertNull( ok, BrandUrls.problem( ok ) );
    }
  }

  @Test
  public void everythingElseIsRefused() {
    for ( String bad : List.of( "http://docs.acme.example", "javascript:alert(1)", "data:text/html,x", "https://",
      "https:///path", "https://user:pass@bank.example", "https://bank.example@evil.example", "//evil.example",
      "/\\evil.example", "ftp://x.example", "https://x.example/a b", "HTTPS://" ) ) {
      assertNotNull( bad, BrandUrls.problem( bad ) );
    }
  }

  @Test
  public void everyLinkFieldIsChecked() throws Exception {
    List<BrandProblem> e = new ArrayList<>();
    BrandUrls.check( new ObjectMapper().readTree( "{\"links\":{\"help\":\"http://a\",\"support\":\"https://ok.example\","
      + "\"status\":\"//x\"},\"legal\":{\"terms\":\"ftp://t\",\"privacy\":\"https://u@p.example\"},"
      + "\"layout\":{\"homeBanner\":{\"text\":\"x\",\"linkUrl\":\"javascript:x\"}}}" ), e );
    assertEquals( List.of( "links.help", "links.status", "legal.terms", "legal.privacy", "layout.homeBanner.linkUrl" ),
      e.stream().map( BrandProblem::field ).toList() );
  }
}
