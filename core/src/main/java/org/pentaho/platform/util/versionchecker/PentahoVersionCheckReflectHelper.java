/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU General Public License, version 2 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/gpl-2.0.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 *
 * Copyright (c) 2002-2018 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.util.versionchecker;

import org.apache.commons.logging.Log;
import org.dom4j.Document;
import org.dom4j.Element;
import org.pentaho.platform.engine.services.solution.PentahoEntityResolver;
import org.pentaho.platform.util.messages.Messages;
import org.pentaho.platform.util.xml.dom4j.XmlDom4JHelper;

import java.util.Iterator;
import java.util.List;

public class PentahoVersionCheckReflectHelper {

  /**
   * Helix never checks Pentaho's version service (CWBA-993): the pentaho-versionchecker library is not shipped, and
   * this stays false even if it is put on the class path. Callers already treat false as "version check disabled".
   */
  public static boolean isVersionCheckerAvailable() {
    return false;
  }

  /** @return always null, as when the version checker is unavailable (CWBA-993). */
  public static List performVersionCheck( final boolean ignoreExistingUpdates, final int versionRequestFlags ) {
    return null;
  }

  public static String logVersionCheck( final List results, final Log logger ) {
    String output = null;
    if ( ( results != null ) && ( results.size() > 0 ) ) {
      String result = results.get( 0 ).toString();
      try {
        Document doc = XmlDom4JHelper.getDocFromString( result, new PentahoEntityResolver() );
        if ( doc != null ) {
          List nodes = doc.selectNodes( "//update" ); //$NON-NLS-1$
          Iterator nodeIter = nodes.iterator();
          while ( nodeIter.hasNext() ) {
            Element updateElement = (Element) nodeIter.next();

            String title = updateElement.attributeValue( "title" ); //$NON-NLS-1$
            String version = updateElement.attributeValue( "version" ); //$NON-NLS-1$
            String type = updateElement.attributeValue( "type" ); //$NON-NLS-1$
            String downloadurl = XmlDom4JHelper.getNodeText( "downloadurl", updateElement ); //$NON-NLS-1$
            if ( downloadurl != null ) {
              downloadurl = downloadurl.trim();
            }
            logger.info( Messages.getInstance().getString(
                "VersionCheck.UPDATE_MESSAGE", title, version, type, downloadurl ) ); //$NON-NLS-1$
          }

          nodes = doc.selectNodes( "//error" ); //$NON-NLS-1$
          nodeIter = nodes.iterator();
          while ( nodeIter.hasNext() ) {
            Element errorElement = (Element) nodeIter.next();
            String message = errorElement.getText();
            logger.info( Messages.getInstance().getString( "VersionCheck.ERROR_MESSAGE", message ) ); //$NON-NLS-1$
          }
        }
        output = result;
      } catch ( Exception e ) {
        output =
            "<vercheck><error><[!CDATA[" + Messages.getInstance().getString( "VersionCheck.ERROR_MESSAGE", e.getMessage() ) + "]]></error></vercheck>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      }
    } else {
      output =
          "<vercheck><error><[!CDATA[" + Messages.getInstance().getString( "VersionCheck.NO_RESULT_MESSAGE" ) + "]]></error></vercheck>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }
    return output;
  }
}
