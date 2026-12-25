/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.security.policy.rolebased.actions;

/**
 * Lets PDI clients receive the stored passwords of the server's shared database connections.
 */
public class UseSharedConnectionsAction extends AbstractAuthorizationAction {
  public static final String NAME = "org.pentaho.repository.use-shared-connections";

  @Override
  public String getName() {
    return NAME;
  }

  @Override
  public String getLocalizedDisplayName( String localeString ) {
    return getResourceBundle( localeString ).getString( NAME );
  }
}
