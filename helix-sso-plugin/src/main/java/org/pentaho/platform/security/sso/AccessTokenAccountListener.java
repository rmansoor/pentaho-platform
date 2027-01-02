/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import com.crosswalkdata.platform.security.tokens.AccessTokenStore;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener;

/**
 * Ends a user's access tokens with their account. Published as an {@link IUserAccountListener} (CWBA-836), so it hears
 * about every user, local or SSO, however the change was made:
 * <ul>
 *   <li>{@code REMOVED}: the user's tokens are revoked;</li>
 *   <li>{@code CREATED}: an account made under a name starts without tokens, so any still kept for that name (for
 *   example, from a removal made while this plugin wasn't running) are revoked too.</li>
 * </ul>
 * A local user has no identifier that outlives a removal and differs for the next account with the same name (the
 * repository derives its user ids from the name), so tokens are ended by these two changes rather than bound to one.
 * SSO users' tokens are also bound to their identity provider account, and are revoked when an administrator removes
 * them there ({@link FederatedUsersResource}).
 */
public class AccessTokenAccountListener implements IUserAccountListener {

  private static final Log logger = LogFactory.getLog( AccessTokenAccountListener.class );

  private final AccessTokenStore tokens;

  public AccessTokenAccountListener( AccessTokenStore tokens ) {
    this.tokens = tokens;
  }

  @Override
  public void accountChanged( AccountChange change ) {
    if ( change.getChange() != Change.REMOVED && change.getChange() != Change.CREATED ) {
      return;
    }
    try {
      int revoked = tokens.revokeAllOf( change.getUser() );
      if ( revoked > 0 ) {
        logger.info( revoked + " access token(s) of " + change.getUser() + " revoked: " + change );
      }
    } catch ( Exception e ) {
      // the account change stands; say so loudly, the tokens can still be revoked by hand
      logger.error( "The access tokens of " + change.getUser() + " could not be revoked after " + change
        + "; revoke them in Administration > Users: " + e.getClass().getSimpleName() );
    }
  }
}
