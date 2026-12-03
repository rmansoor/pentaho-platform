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

import java.util.Calendar;

import org.apache.jackrabbit.oak.api.Type;
import org.apache.jackrabbit.oak.spi.commit.CommitInfo;
import org.apache.jackrabbit.oak.spi.commit.DefaultEditor;
import org.apache.jackrabbit.oak.spi.commit.Editor;
import org.apache.jackrabbit.oak.spi.commit.EditorProvider;
import org.apache.jackrabbit.oak.spi.state.NodeBuilder;
import org.apache.jackrabbit.oak.spi.state.NodeState;
import org.apache.jackrabbit.util.ISO8601;
import org.pentaho.platform.repository2.unified.jcr.JcrIntendedValues;

/**
 * Records what Pentaho asked for and Oak ignores (CWBA-122), as Jackrabbit 2 did, for the thread's current operation
 * ({@link JcrIntendedValues}):
 * <ul>
 * <li>a lock's owner info (DefaultLockHelper's owner, date and message) as {@code jcr:lockOwner}, where Oak puts the
 * user id. Oak uses the owner only for relaxed locking, which Pentaho does not enable: holding a lock still takes its
 * token;</li>
 * <li>a checkin's date as the new version's {@code jcr:created} (imports and restores keep the original date). Must
 * run after Oak's version hook, which makes the version.</li>
 * </ul>
 * Nothing is done for commits made while neither is set.
 */
public class PentahoIntendedValuesHook implements EditorProvider {

  static final String JCR_LOCK_OWNER = "jcr:lockOwner";

  static final String JCR_CREATED = "jcr:created";

  static final String NT_VERSION = "nt:version";

  @Override
  public Editor getRootEditor( NodeState before, NodeState after, NodeBuilder builder, CommitInfo info ) {
    String lockOwner = JcrIntendedValues.lockOwner();
    Calendar created = JcrIntendedValues.versionCreated();
    if ( lockOwner == null && created == null ) {
      return null;
    }
    return new IntendedValuesEditor( builder, lockOwner, created == null ? null : ISO8601.format( created ) );
  }

  private static final class IntendedValuesEditor extends DefaultEditor {
    private final NodeBuilder builder;

    private final String lockOwner;

    private final String created;

    IntendedValuesEditor( NodeBuilder builder, String lockOwner, String created ) {
      this.builder = builder;
      this.lockOwner = lockOwner;
      this.created = created;
    }

    @Override
    public void propertyAdded( org.apache.jackrabbit.oak.api.PropertyState after ) {
      if ( lockOwner != null && JCR_LOCK_OWNER.equals( after.getName() ) ) {
        builder.setProperty( JCR_LOCK_OWNER, lockOwner );
      }
    }

    @Override
    public void propertyChanged( org.apache.jackrabbit.oak.api.PropertyState before,
                                 org.apache.jackrabbit.oak.api.PropertyState after ) {
      propertyAdded( after );
    }

    @Override
    public Editor childNodeAdded( String name, NodeState after ) {
      NodeBuilder child = builder.child( name );
      if ( created != null && NT_VERSION.equals( after.getName( "jcr:primaryType" ) ) ) {
        child.setProperty( JCR_CREATED, created, Type.DATE );
      }
      return new IntendedValuesEditor( child, lockOwner, created );
    }

    @Override
    public Editor childNodeChanged( String name, NodeState before, NodeState after ) {
      return new IntendedValuesEditor( builder.child( name ), lockOwner, created );
    }
  }
}
