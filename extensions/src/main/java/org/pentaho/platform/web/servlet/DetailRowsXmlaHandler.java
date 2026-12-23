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


package org.pentaho.platform.web.servlet;

import mondrian.olap.Access;
import mondrian.olap.Cube;
import mondrian.olap.Dimension;
import mondrian.olap.Hierarchy;
import mondrian.olap.Role;
import mondrian.rolap.RolapConnection;
import mondrian.xmla.XmlaConstants;
import mondrian.xmla.XmlaException;
import mondrian.xmla.XmlaHandler;
import mondrian.xmla.XmlaRequest;
import mondrian.xmla.XmlaResponse;
import org.olap4j.OlapConnection;
import org.olap4j.metadata.XmlaConstants.Method;

import java.util.Collections;
import java.util.Locale;

/**
 * Answers DRILLTHROUGH only for roles that see every hierarchy of the catalog's cubes in full. For any other role, or
 * when its access can't be read, the request is refused. Queries that return cells are passed on unchanged.
 */
class DetailRowsXmlaHandler extends XmlaHandler {

  DetailRowsXmlaHandler( ConnectionFactory connectionFactory ) {
    super( connectionFactory );
  }

  @Override
  public void process( XmlaRequest request, XmlaResponse response ) throws XmlaException {
    if ( request.getMethod() == Method.EXECUTE && asksForRows( request.getStatement() ) && !seesAll( request ) ) {
      throw new XmlaException( XmlaConstants.CLIENT_FAULT_FC, XmlaConstants.HSB_DRILL_THROUGH_NOT_ALLOWED_CODE,
        XmlaConstants.HSB_DRILL_THROUGH_NOT_ALLOWED_FAULT_FS,
        new UnsupportedOperationException( "Drill-through over XMLA isn't available for your role in this catalog" ) );
    }
    super.process( request, response );
  }

  /** Any mention counts, also in a comment or a name: Mondrian itself takes such a request for a drill-through. */
  static boolean asksForRows( String statement ) {
    return statement != null && statement.toLowerCase( Locale.ROOT ).contains( "drillthrough" );
  }

  private boolean seesAll( XmlaRequest request ) {
    try ( OlapConnection connection = getConnection( request, Collections.emptyMap() ) ) {
      RolapConnection rolap = connection.unwrap( RolapConnection.class );
      Role role = rolap.getRole();
      for ( Cube cube : rolap.getSchema().getCubes() ) {
        // a cube the role can't see can't be queried either
        if ( role.getAccess( cube ) == Access.NONE ) {
          continue;
        }
        for ( Dimension dimension : cube.getDimensions() ) {
          for ( Hierarchy hierarchy : dimension.getHierarchies() ) {
            // also for a hidden hierarchy: the statement can ask for its columns
            if ( role.getAccess( hierarchy ) != Access.ALL ) {
              return false;
            }
          }
        }
      }
      return true;
    } catch ( XmlaException e ) {
      throw e; // no such catalog, XMLA switched off, no permission: the same answer as without this check
    } catch ( Exception e ) {
      return false;
    }
  }
}
