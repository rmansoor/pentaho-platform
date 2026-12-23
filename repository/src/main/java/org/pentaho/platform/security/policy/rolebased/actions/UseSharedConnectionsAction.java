/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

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
