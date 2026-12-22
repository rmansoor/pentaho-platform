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

import org.pentaho.helix.plugins.sign.TrustedKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.Properties;

/**
 * The Plugin Manager's settings, read at each use so an administrator's change needs no restart.
 * <ul>
 *   <li>{@code .plugin-manager/trusted-keys.json}: the public keys packages are checked against (format in
 *   helix-plugin-core's TrustedKeys). Missing or unreadable means no key is trusted, so only unsigned packages could
 *   pass, and only when allowed.</li>
 *   <li>{@code .plugin-manager/plugin-manager.properties}: {@code allow-unsigned=true} lets unsigned packages in
 *   (for development servers; off unless set). A package with a signature that doesn't check is refused either
 *   way.</li>
 *   <li>{@code auto-rollback=true} in the same file: an upgrade whose plugin does not load is rolled back to the kept
 *   previous version at the next start (CWBA-559; off unless set).</li>
 *   <li>{@code live-connectors=false} in the same file: a new connector-only plugin waits for the next start like any
 *   other install, instead of being usable at once (CWBA-633; on unless set).</li>
 * </ul>
 */
public record PluginManagerConfig( TrustedKeys trusted, boolean allowUnsigned, boolean autoRollback,
                                   boolean liveConnectors ) {

  private static final Logger log = LoggerFactory.getLogger( PluginManagerConfig.class );

  public static PluginManagerConfig load( PluginManagerFolders folders ) {
    TrustedKeys keys = TrustedKeys.of( List.of() );
    if ( Files.isRegularFile( folders.trustedKeys() ) ) {
      try {
        keys = TrustedKeys.read( folders.trustedKeys() );
      } catch ( IOException e ) {
        log.error( "Plugin Manager: {} can't be read, so no signing key is trusted: {}", folders.trustedKeys(),
          e.getMessage() );
      }
    }
    boolean unsigned = false;
    boolean rollback = false;
    boolean live = true;
    if ( Files.isRegularFile( folders.settings() ) ) {
      Properties p = new Properties();
      try ( InputStream in = Files.newInputStream( folders.settings() ) ) {
        p.load( in );
        unsigned = Boolean.parseBoolean( p.getProperty( "allow-unsigned", "false" ).trim() );
        rollback = Boolean.parseBoolean( p.getProperty( "auto-rollback", "false" ).trim() );
        live = !"false".equalsIgnoreCase( p.getProperty( "live-connectors", "true" ).trim() );
      } catch ( IOException e ) {
        log.error( "Plugin Manager: {} can't be read: {}", folders.settings(), e.getMessage() );
      }
    }
    return new PluginManagerConfig( keys, unsigned, rollback, live );
  }
}
