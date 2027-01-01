/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.actions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ManageBrandingActionTest {

  @Test
  public void hasItsNameAndTextsInEveryShippedLanguage() {
    ManageBrandingAction action = new ManageBrandingAction();
    assertEquals( "org.pentaho.helix.branding.manage", action.getName() );
    assertEquals( ManageBrandingAction.NAME, action.getName() );
    assertEquals( "Manage Branding", action.getLocalizedDisplayName( "en" ) );
    assertEquals( "Branding verwalten", action.getLocalizedDisplayName( "de" ) );
    assertEquals( "G\u00e9rer l'image de marque", action.getLocalizedDisplayName( "fr" ) );
    assertEquals( "\u7ba1\u7406\u54c1\u724c", action.getLocalizedDisplayName( "zh_CN" ) );
    assertTrue( action.getLocalizedDescription( "en" ), action.getLocalizedDescription( "en" ).startsWith(
      "Change the product name, logos, colours" ) );
    assertTrue( action.getLocalizedDescription( "de" ).startsWith( "Produktname, Logos, Farben" ) );
  }
}
