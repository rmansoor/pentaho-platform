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

package org.pentaho.platform.repository2.unified.jcr.backend.oak;

import java.util.Collections;

import org.apache.jackrabbit.JcrConstants;
import org.apache.jackrabbit.oak.api.Type;
import org.apache.jackrabbit.oak.plugins.name.NamespaceConstants;
import org.apache.jackrabbit.oak.plugins.name.Namespaces;
import org.apache.jackrabbit.oak.spi.lifecycle.RepositoryInitializer;
import org.apache.jackrabbit.oak.spi.state.NodeBuilder;

/**
 * The Oak indexes Pentaho's queries need (CWBA-122). Jackrabbit 2 indexed every property in its Lucene search index;
 * Oak indexes only what is declared, and traverses the repository for anything else.
 * <ul>
 * <li>{@value #TRASH_INDEX}: the trash lookup (DefaultDeleteHelper#getDeletedFiles), deleted files by their original
 * parent folder.</li>
 * </ul>
 * Runs on every start, after Oak's initial content; an index that exists already is left as it is.
 */
public class PentahoIndexInitializer implements RepositoryInitializer {

  static final String TRASH_INDEX = "pentahoTrashOrigParentFolderPath";

  /** PentahoJcrConstants#PHO_NS. */
  static final String PHO_NS = "http://www.pentaho.org/jcr/2.0";

  static final String ORIG_PARENT_FOLDER_PATH = "origParentFolderPath";

  @Override
  public void initialize( NodeBuilder root ) {
    if ( !root.hasChildNode( "oak:index" ) || !root.hasChildNode( JcrConstants.JCR_SYSTEM ) ) {
      return;
    }
    NodeBuilder index = root.child( "oak:index" );
    if ( !index.hasChildNode( TRASH_INDEX ) ) {
      // the index names a Pentaho property: its namespace must be known, as it is once Pentaho first logs in
      String prefix = Namespaces.addCustomMapping(
        root.child( JcrConstants.JCR_SYSTEM ).child( NamespaceConstants.REP_NAMESPACES ), PHO_NS, "pho" );
      index.child( TRASH_INDEX )
        .setProperty( JcrConstants.JCR_PRIMARYTYPE, "oak:QueryIndexDefinition", Type.NAME )
        .setProperty( "type", "property" )
        .setProperty( "propertyNames", Collections.singletonList( prefix + ":" + ORIG_PARENT_FOLDER_PATH ),
          Type.NAMES )
        .setProperty( "reindex", true );
    }
  }
}
