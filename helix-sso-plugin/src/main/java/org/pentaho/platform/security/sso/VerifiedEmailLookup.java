/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import java.util.function.Function;

/**
 * Published to the platform as {@code Function} with id {@code helix.verifiedEmail} (CWBA-810): given one user name,
 * the email address their identity provider verified at their last sign-in, else null. Plugins use it to send mail
 * (alerts, mentions) without trusting an address the provider didn't vouch for. It answers for one name at a time and
 * offers no way to list users or addresses.
 */
public class VerifiedEmailLookup implements Function<String, String> {
  public static final String ID = "helix.verifiedEmail";

  private final FederatedUserStore store;

  public VerifiedEmailLookup( FederatedUserStore store ) {
    this.store = store;
  }

  @Override
  public String apply( String user ) {
    return user == null || user.isBlank() ? null : store.verifiedEmail( user );
  }
}
