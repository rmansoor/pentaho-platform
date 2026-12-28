/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.policy.rolebased.actions;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ManagePluginsActionTest {

  @Test
  public void hasItsNameAndTextsInEnglishAndGerman() {
    ManagePluginsAction action = new ManagePluginsAction();
    assertEquals( "org.pentaho.helix.plugins.manage", action.getName() );
    assertEquals( "Manage Plugins", action.getLocalizedDisplayName( "en" ) );
    assertEquals( "Plugins verwalten", action.getLocalizedDisplayName( "de" ) );
    assertEquals( true, action.getLocalizedDescription( "en" ).startsWith( "Install, upgrade, roll back" ) );
  }
}
