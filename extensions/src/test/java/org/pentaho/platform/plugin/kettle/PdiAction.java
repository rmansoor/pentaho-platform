/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.kettle;

import org.pentaho.platform.api.action.IAction;

/** A stand-in with the name of the PDI plugin's action, which isn't on this class path. */
public class PdiAction implements IAction {
  @Override
  public void execute() {
    throw new AssertionError( "a pipeline must not run in the server here" );
  }
}
