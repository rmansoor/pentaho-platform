/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.manager;

import com.crosswalkdata.platform.security.tokens.AccessTokenStore;
import com.crosswalkdata.platform.security.tokens.RepositoryAccessTokenPersistence;

import java.time.Duration;
import java.util.regex.Pattern;

/**
 * The Plugin Manager's tokens for scripts (CWBA-565): {@code hpm_...}, made for a script account and good for the Plugin
 * Manager's API only. Kept as hashes in {@code /etc/plugin-manager/tokens} (a system folder), each record sealed with
 * the key in {@code system/.plugin-manager/record.key}. Same store as the other access tokens, with its own prefix,
 * folder and key, so neither kind is taken for the other.
 */
public final class PluginManagerTokens {

  public static final String PREFIX = "hpm_";
  public static final String FOLDER = "/etc/plugin-manager/tokens";
  public static final String KEY_FOLDER = "system/" + PluginManagerFolders.ROOT;
  /** The longest a token may be valid. */
  public static final Duration LONGEST = Duration.ofDays( 366 );
  /** A script account's name: lower case, digits and '-', 2 to 40 characters. */
  public static final Pattern ACCOUNT = Pattern.compile( "^[a-z][a-z0-9-]{1,39}$" );

  private static volatile AccessTokenStore store;

  private PluginManagerTokens() {
  }

  /** The server's store, made at first use. */
  public static AccessTokenStore store() {
    AccessTokenStore s = store;
    if ( s == null ) {
      synchronized ( PluginManagerTokens.class ) {
        if ( store == null ) {
          store = new AccessTokenStore( new RepositoryAccessTokenPersistence( FOLDER, KEY_FOLDER ), PREFIX );
        }
        s = store;
      }
    }
    return s;
  }

  /** For tests: use this store (null: the server's again). */
  static void use( AccessTokenStore replacement ) {
    store = replacement;
  }
}
