/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.repository;

import com.crosswalkdata.platform.api.permissions.IPluginAccess;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.IPentahoRegistrableObjectFactory;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.util.Optional;

/**
 * For tests of the repository web services (CWBA-1155): the server always publishes its plugin access, and without it
 * files are refused to non-administrators. This publishes one that guards nothing; remove it after the test.
 */
public final class NothingGuarded {

  private NothingGuarded() {
  }

  public static IPentahoObjectRegistration register() {
    return PentahoSystem.registerObject( (IPluginAccess) ( user, file ) -> Optional.empty(),
      IPentahoRegistrableObjectFactory.Types.INTERFACES );
  }
}
