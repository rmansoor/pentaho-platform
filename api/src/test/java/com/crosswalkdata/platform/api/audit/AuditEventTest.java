/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.api.audit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** CWBA-1020. */
class AuditEventTest {

  @Test
  void anEventIsNowAndOkUnlessToldOtherwise() {
    long before = System.currentTimeMillis();
    AuditEvent e = AuditEvent.of( AuditEvent.DELETE ).actor( "suzy" ).target( "/public/a.prpt" ).build();
    assertTrue( e.getAt() >= before );
    assertEquals( AuditEvent.Outcome.OK, e.getOutcome() );
    assertEquals( "ok", e.getOutcome().code() );
    assertNull( e.getDetail() );
  }

  @Test
  void pluginsMayUseTheirOwnTypesButOnlyShortLowerCaseWords() {
    assertEquals( "dataset-publish", AuditEvent.of( "dataset-publish" ).build().getType() );
    for ( String bad : new String[] { null, "", "Sign-in", "a b", "x".repeat( 33 ), "1abc", "drop;table" } ) {
      try {
        AuditEvent.of( bad );
        fail( "accepted " + bad );
      } catch ( IllegalArgumentException expected ) {
        // refused
      }
    }
  }

  @Test
  void textIsCutToTheColumnAndControlCharactersAreRemoved() {
    AuditEvent e = AuditEvent.of( AuditEvent.SECURITY ).detail( "x".repeat( 5000 ) ).target( "a\nb\u0000c" ).build();
    assertEquals( AuditEvent.MAX_DETAIL, e.getDetail().length() );
    assertTrue( e.getDetail().endsWith( "…" ) );
    assertEquals( "a b c", e.getTarget() );
  }
}
