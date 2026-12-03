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




package org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders;

import org.pentaho.platform.repository2.unified.jcr.sejcr.NodeTypeDefinitionProvider;

import javax.jcr.RepositoryException;
import javax.jcr.ValueFactory;
import javax.jcr.nodetype.NodeTypeDefinition;
import javax.jcr.nodetype.NodeTypeManager;
import javax.jcr.nodetype.NodeTypeTemplate;

import static org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.NodeTypeDefinitionProviderUtils.PHO_NT;

// Equivalent CND:
// [pho_nt:pentahoTrashFolder] > pho_nt:pentahoInternalFolder
// // not 'orderable'

/**
 * The type of a user's {@code .trash} folder on Oak (CWBA-125). An internal folder keeps its children in order, which
 * Oak stores as one list of every child's name on the folder: each deletion rewrote the whole list, so moving a file
 * to a trash of n files cost O(n) (a 7 MB write per deletion at 25,000 files). Nothing reads the trash in stored order
 * (deleted files are sorted when listed), so the trash folder does without.
 * <p>
 * A subtype of the internal folder, so it is allowed wherever one is (a Pentaho folder's children) and is one for
 * {@code isNodeType}. Oak does not inherit orderable children from a supertype; Jackrabbit 2 would. Only the Oak backend
 * registers it; {@code DefaultDeleteHelper} uses it only where it is registered.
 */
public class TrashFolderNtdProvider implements NodeTypeDefinitionProvider {

  public static final String NAME = "pentahoTrashFolder"; //$NON-NLS-1$

  @SuppressWarnings( "unchecked" )
  @Override
  public NodeTypeDefinition getNodeTypeDefinition( final NodeTypeManager ntMgr, final ValueFactory vFac )
    throws RepositoryException {
    NodeTypeTemplate t = ntMgr.createNodeTypeTemplate();
    t.setName( PHO_NT + NAME );
    t.setDeclaredSuperTypeNames( new String[] { PHO_NT + "pentahoInternalFolder" } ); //$NON-NLS-1$
    t.setOrderableChildNodes( false );
    return t;
  }
}
