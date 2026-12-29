/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security;

import java.util.regex.Pattern;

/**
 * CWBA-951: which names a new local user or role may have. The rule applies only when a user or role is created (REST,
 * SOAP, import, start-up), never to names that already exist, nor to names that come from LDAP or single sign-on.
 * <ul>
 *   <li>A user name: 1 to 100 letters, digits and {@code . _ - @ +}, starting with a letter or digit. "suzy",
 *   "j.smith", "a_b-c", "user@corp.com" and "josé" are fine; spaces, apostrophes and other symbols are not.</li>
 *   <li>A role name: 1 to 100 letters, digits, spaces and {@code . _ - @ ( )}, starting with a letter or digit, with no
 *   space at the end and no two spaces in a row ("Business Analyst").</li>
 * </ul>
 * Letters and digits are any script's ({@code \p{L}}, {@code \p{N}}), with their combining marks.
 */
public final class AccountNames {

  public static final int MAX_LENGTH = 100;

  public static final String USER_RULE = "A user name may use only letters, digits and . _ - @ +, starting with a letter "
    + "or digit, up to " + MAX_LENGTH + " characters. Spaces, apostrophes (') and other symbols are not allowed.";

  public static final String ROLE_RULE = "A role name may use only letters, digits, spaces and . _ - @ ( ), starting "
    + "with a letter or digit, up to " + MAX_LENGTH + " characters, with no space at the end and no two spaces in a row.";

  private static final Pattern USER = Pattern.compile( "[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}._@+\\-]*" );
  private static final Pattern ROLE = Pattern.compile( "[\\p{L}\\p{N}](?:[\\p{L}\\p{M}\\p{N}._@()\\-]| (?! ))*" );

  private AccountNames() {
  }

  /** True when a new local user may have this name. */
  public static boolean isValidUserName( String name ) {
    return name != null && name.length() <= MAX_LENGTH && USER.matcher( name ).matches();
  }

  /** True when a new role may have this name. */
  public static boolean isValidRoleName( String name ) {
    return name != null && name.length() <= MAX_LENGTH && ROLE.matcher( name ).matches() && !name.endsWith( " " );
  }

  /** Refuses a user name a new local user may not have. */
  public static void checkUserName( String name ) {
    if ( !isValidUserName( name ) ) {
      throw new InvalidAccountNameException( USER_RULE );
    }
  }

  /** Refuses a name a new role may not have. */
  public static void checkRoleName( String name ) {
    if ( !isValidRoleName( name ) ) {
      throw new InvalidAccountNameException( ROLE_RULE );
    }
  }

  /**
   * True when a name from LDAP or single sign-on has characters that would be markup in a page or mail, or control
   * characters. Such names are not refused (the identity provider owns them); the sign-in is logged.
   */
  public static boolean looksLikeMarkup( String name ) {
    if ( name == null ) {
      return false;
    }
    for ( int i = 0; i < name.length(); i++ ) {
      char c = name.charAt( i );
      if ( c == '<' || c == '>' || c == '"' || c == '\'' || c == '`' || Character.isISOControl( c ) ) {
        return true;
      }
    }
    return false;
  }
}
