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

package org.pentaho.platform.plugin.kettle;

import org.pentaho.platform.api.action.IAction;

/** A stand-in with the name of the PDI plugin's action, which isn't on this class path. */
public class PdiAction implements IAction {
  @Override
  public void execute() {
    throw new AssertionError( "a pipeline must not run in the server here" );
  }
}
