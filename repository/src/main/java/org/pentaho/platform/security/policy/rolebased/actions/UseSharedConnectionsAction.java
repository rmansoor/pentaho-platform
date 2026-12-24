/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.security.policy.rolebased.actions;

import edu.umd.cs.findbugs.annotations.NonNull;

/** Lets PDI clients receive the stored passwords of the server's shared database connections. */
public class UseSharedConnectionsAction extends AbstractLocalizedAuthorizationAction {
  public static final String NAME = "org.pentaho.repository.use-shared-connections";

  @NonNull
  @Override
  public String getName() {
    return NAME;
  }
}
