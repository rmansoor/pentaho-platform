/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.kettle;

import org.pentaho.platform.api.action.IAction;

/** A stand-in with the name of the PDI plugin's action, which isn't on this class path. */
public class PdiAction implements IAction {
  /** Where the PDI plugin's action keeps its run (CWBA-1194 reads them by name). */
  public org.pentaho.di.job.Job localJob;
  public org.pentaho.di.trans.Trans localTrans;

  @Override
  public void execute() {
    throw new AssertionError( "a pipeline must not run in the server here" );
  }
}
