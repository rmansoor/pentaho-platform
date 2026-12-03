/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified.jcr.backend.oak.platform;

import org.apache.jackrabbit.oak.spi.commit.CommitInfo;
import org.apache.jackrabbit.oak.spi.commit.DefaultEditor;
import org.apache.jackrabbit.oak.spi.commit.Editor;
import org.apache.jackrabbit.oak.spi.commit.EditorProvider;
import org.apache.jackrabbit.oak.spi.security.user.util.PasswordUtil;
import org.apache.jackrabbit.oak.spi.state.NodeBuilder;
import org.apache.jackrabbit.oak.spi.state.NodeState;

/**
 * Keeps Pentaho's own password hashes on Oak (CWBA-121). Pentaho hashes passwords itself
 * (DefaultPentahoPasswordEncoder) and checks them itself; Jackrabbit 2 stored such a hash as given
 * (PentahoUserManagerImpl), but Oak hashes every password set through the user API again, so Pentaho's check would
 * fail and nobody could log in. {@link OakUserManagerProvider#storePassword} therefore puts the intended hash in
 * {@value #MARKER} on the user, and on commit this moves it into {@code rep:password}.
 * <p>
 * Only on {@code rep:User} nodes and only for a value that is a hash; the marker is always removed. Whoever may write
 * a user node's properties can set its password this way, which a user administrator can already do with
 * changePassword.
 */
public class PentahoPasswordHashHook implements EditorProvider {

  /** The property OakUserManagerProvider writes the intended hash to. */
  public static final String MARKER = "pentahoPasswordHash";

  static final String REP_PASSWORD = "rep:password";

  @Override
  public Editor getRootEditor( NodeState before, NodeState after, NodeBuilder builder, CommitInfo info ) {
    return new HashEditor( builder );
  }

  private static final class HashEditor extends DefaultEditor {
    private final NodeBuilder builder;

    HashEditor( NodeBuilder builder ) {
      this.builder = builder;
    }

    @Override
    public void leave( NodeState before, NodeState after ) {
      if ( !builder.hasProperty( MARKER ) ) {
        return;
      }
      String hash = builder.getString( MARKER );
      if ( "rep:User".equals( builder.getName( "jcr:primaryType" ) ) && hash != null
        && !PasswordUtil.isPlainTextPassword( hash ) ) {
        builder.setProperty( REP_PASSWORD, hash );
      }
      builder.removeProperty( MARKER );
    }

    @Override
    public Editor childNodeAdded( String name, NodeState after ) {
      return new HashEditor( builder.child( name ) );
    }

    @Override
    public Editor childNodeChanged( String name, NodeState before, NodeState after ) {
      return new HashEditor( builder.child( name ) );
    }
  }
}
