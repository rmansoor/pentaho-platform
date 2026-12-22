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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One line per Plugin Manager action, on its own logger ({@code org.pentaho.helix.audit.plugins}), which the shipped
 * log4j2.xml keeps at INFO although org.pentaho is at ERROR (CWBA-561 adds who did it for every changing endpoint).
 */
public final class PluginAudit {

  public static final String LOGGER = "org.pentaho.helix.audit.plugins";
  private static final Logger audit = LoggerFactory.getLogger( LOGGER );

  private PluginAudit() {
  }

  public static void line( String action, String id, String version, String detail ) {
    audit.info( "action={} plugin={} version={} {}", action, id, version, detail == null ? "" : detail );
  }
}
