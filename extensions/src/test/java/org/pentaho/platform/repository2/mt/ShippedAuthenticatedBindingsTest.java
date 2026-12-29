/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.mt;

import static org.junit.Assert.assertEquals;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * CWBA-788: the shipped server saves singleTenantAuthenticatedAuthorityRoleBindingList as Authenticated's bindings when
 * it makes a tenant, and those override bootstrapRoleBindingMap; the two must say the same. The repository fixture the
 * fresh-tenant IT runs on must say it too.
 */
public class ShippedAuthenticatedBindingsTest {

  static final File SHIPPED =
    new File( "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/repository.spring.xml" );
  static final File IT_FIXTURE = new File( "src/it/resources/repository.spring.xml" );

  @Test
  public void theShippedListMatchesTheBootstrapMap() throws Exception {
    Document shipped = parse( SHIPPED );
    List<String> list = list( shipped );
    assertEquals( bootstrapAuthenticated( shipped ), list );
    assertEquals( java.util.Arrays.asList( "org.pentaho.repository.read", "org.pentaho.repository.create",
      "org.pentaho.scheduler.manage" ), list );
  }

  @Test
  public void theFreshTenantItRunsWithTheShippedList() throws Exception {
    assertEquals( list( parse( SHIPPED ) ), list( parse( IT_FIXTURE ) ) );
  }

  static Document parse( File f ) throws Exception {
    DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
    dbf.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    return dbf.newDocumentBuilder().parse( f );
  }

  static List<String> list( Document d ) {
    NodeList lists = d.getElementsByTagName( "util:list" );
    for ( int i = 0; i < lists.getLength(); i++ ) {
      Element e = (Element) lists.item( i );
      if ( "singleTenantAuthenticatedAuthorityRoleBindingList".equals( e.getAttribute( "id" ) ) ) {
        return values( e );
      }
    }
    throw new AssertionError( "no singleTenantAuthenticatedAuthorityRoleBindingList" );
  }

  static List<String> bootstrapAuthenticated( Document d ) {
    NodeList maps = d.getElementsByTagName( "util:map" );
    for ( int i = 0; i < maps.getLength(); i++ ) {
      Element map = (Element) maps.item( i );
      if ( !"bootstrapRoleBindingMap".equals( map.getAttribute( "id" ) ) ) {
        continue;
      }
      NodeList entries = map.getElementsByTagName( "entry" );
      for ( int j = 0; j < entries.getLength(); j++ ) {
        Element entry = (Element) entries.item( j );
        if ( "singleTenantAuthenticatedAuthorityName".equals( entry.getAttribute( "key-ref" ) ) ) {
          return values( entry );
        }
      }
    }
    throw new AssertionError( "no Authenticated entry in bootstrapRoleBindingMap" );
  }

  private static List<String> values( Element e ) {
    List<String> out = new ArrayList<>();
    NodeList values = e.getElementsByTagName( "value" );
    for ( int i = 0; i < values.getLength(); i++ ) {
      out.add( values.item( i ).getTextContent().trim() );
    }
    return out;
  }
}
