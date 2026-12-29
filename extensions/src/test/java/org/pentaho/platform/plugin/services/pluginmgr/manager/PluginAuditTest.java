/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PluginAuditTest {

  @Test
  public void oneLinePerActionWhateverTheNamesHoldInside() {
    assertEquals( "evil user action=x", PluginAudit.clean( "evil\nuser action=x" ) );
    assertEquals( "a  b", PluginAudit.clean( "a\r\tb" ) );
    assertEquals( "-", PluginAudit.clean( null ) );
  }

  @Test
  public void theLoggerIsTheOneTheShippedLogSettingsKeep() {
    assertEquals( "org.pentaho.helix.audit.plugins", PluginAudit.LOGGER );
  }
}
