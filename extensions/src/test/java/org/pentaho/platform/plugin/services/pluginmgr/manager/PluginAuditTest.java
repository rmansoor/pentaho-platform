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
