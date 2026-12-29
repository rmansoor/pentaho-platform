/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class AccountNamesTest {

  @Test
  public void stockAndUsualUserNamesPass() {
    for ( String name : List.of( "admin", "suzy", "pat", "tiffany", "pentahoRepoAdmin", "j.smith", "a_b-c",
      "user@corp.com", "first.last+tag@corp.example", "josé", "Ünal", "王伟", "user1", "1user", "analyst" ) ) {
      assertTrue( AccountNames.isValidUserName( name ), name );
    }
  }

  @Test
  public void markupAndOtherSymbolsAreRefusedInUserNames() {
    for ( String name : List.of( "<img src=x onerror=alert(1)>", "<b>x</b>", "a<b", "a>b", "o'brien", "a\"b", "a`b",
      "a&b", "a/b", "a\\b", "a;b", "a=b", "a%3Cb", "a#b", "a b", " admin", "admin ", "", ".admin", "-admin", "@admin",
      "a\tb", "a\nb", "a\u0000b" ) ) {
      assertFalse( AccountNames.isValidUserName( name ), name );
    }
    assertFalse( AccountNames.isValidUserName( null ) );
    assertTrue( AccountNames.isValidUserName( "a".repeat( 100 ) ) );
    assertFalse( AccountNames.isValidUserName( "a".repeat( 101 ) ) );
  }

  @Test
  public void stockAndSampleRoleNamesPass() {
    for ( String name : List.of( "Administrator", "Authenticated", "Anonymous", "Business Analyst", "Power User",
      "Report Author", "Schedule Power User", "Regional Manager Midwest", "Finance", "Sales (EMEA)", "ops-team",
      "team_1.a", "admins@corp" ) ) {
      assertTrue( AccountNames.isValidRoleName( name ), name );
    }
  }

  @Test
  public void badRoleNamesAreRefused() {
    for ( String name : List.of( "<script>", "R&D", "a/b", "a'b", "a\"b", "Power  User", "Power User ", " Power User",
      "", "(admins)", "a\tb", "a;b", "a%3Cb" ) ) {
      assertFalse( AccountNames.isValidRoleName( name ), name );
    }
    assertFalse( AccountNames.isValidRoleName( null ) );
    assertFalse( AccountNames.isValidRoleName( "a".repeat( 101 ) ) );
  }

  @Test
  public void theRefusalSaysWhatIsAllowed() {
    InvalidAccountNameException e = assertThrows( InvalidAccountNameException.class,
      () -> AccountNames.checkUserName( "o'brien" ) );
    assertEquals( AccountNames.USER_RULE, e.getMessage() );
    assertTrue( e.getMessage().contains( "apostrophes (')" ) );
    e = assertThrows( InvalidAccountNameException.class, () -> AccountNames.checkRoleName( "R&D" ) );
    assertEquals( AccountNames.ROLE_RULE, e.getMessage() );
  }

  @Test
  public void markupInAProviderName() {
    assertTrue( AccountNames.looksLikeMarkup( "<b>x</b>" ) );
    assertTrue( AccountNames.looksLikeMarkup( "o'brien" ) );
    assertTrue( AccountNames.looksLikeMarkup( "a\u0007b" ) );
    assertFalse( AccountNames.looksLikeMarkup( "first last@corp.com" ) );
    assertFalse( AccountNames.looksLikeMarkup( null ) );
  }
}
