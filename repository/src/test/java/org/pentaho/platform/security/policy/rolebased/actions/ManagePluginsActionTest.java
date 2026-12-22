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
