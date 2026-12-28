/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.importer;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * CWBA-1077: a file whose extension has no mime type has no converter, so the repository's exporter leaves it out: the
 * download of one such file is empty, and a backup doesn't hold it. Every format a schedule can write must be known.
 */
public class ScheduledOutputMimeTypesTest {

  /** The formats reports and analyses write when scheduled, and what each must be served as. */
  static final Map<String, String> OUTPUTS = Map.of(
    "pdf", "text/pdf",
    "html", "text/html",
    "xls", "application/vnd.ms-excel",
    "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "csv", "text/csv",
    "rtf", "application/rtf",
    "txt", "text/plain",
    "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document" );

  /** Output formats whose type hides imported files of that kind (see everyScheduledOutputFormatIsAKnownType). */
  static final List<String> HIDDEN_ON_IMPORT = List.of( "html", "txt" );

  private static Map<String, Element> definitions() throws Exception {
    File f = new File( "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/"
      + "ImportHandlerMimeTypeDefinitions.xml" );
    assertTrue( f.getAbsolutePath(), f.isFile() );
    Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse( f );
    Map<String, Element> byExtension = new HashMap<>();
    Map<String, Element> byType = new HashMap<>();
    NodeList defs = doc.getElementsByTagName( "MimeTypeDefinition" );
    for ( int i = 0; i < defs.getLength(); i++ ) {
      Element def = (Element) defs.item( i );
      // CWBA-1093: the handlers keep one definition per mime type, so a second one silently replaces the first, and
      // the first one's extensions are no longer imported (a second text/plain dropped .properties and .sql)
      Element sameType = byType.put( def.getAttribute( "mimeType" ), def );
      assertTrue( "a mime type is defined twice: " + def.getAttribute( "mimeType" ), sameType == null );
      NodeList exts = def.getElementsByTagName( "extension" );
      for ( int j = 0; j < exts.getLength(); j++ ) {
        Element was = byExtension.put( exts.item( j ).getTextContent().trim(), def );
        assertTrue( "an extension is defined twice: " + exts.item( j ).getTextContent(), was == null );
      }
    }
    return byExtension;
  }

  @Test
  public void everyScheduledOutputFormatIsAKnownType() throws Exception {
    Map<String, Element> defs = definitions();
    for ( Map.Entry<String, String> o : OUTPUTS.entrySet() ) {
      Element def = defs.get( o.getKey() );
      assertNotNull( "." + o.getKey() + " outputs would download empty (CWBA-1077)", def );
      assertEquals( o.getKey(), o.getValue(), def.getAttribute( "mimeType" ) );
      // a hidden type hides imported files, not outputs, which the scheduler writes itself. html stays hidden, because
      // plugins import their web pages; txt shares text/plain with .properties and .sql, which must stay hidden
      if ( !HIDDEN_ON_IMPORT.contains( o.getKey() ) ) {
        assertTrue( o.getKey() + " must not be hidden", !"true".equals( def.getAttribute( "hidden" ) ) );
      }
      // no converter named: the default stream converter, which hands the bytes over as they are
      assertTrue( o.getKey(), List.of( "", "streamConverter" ).contains( def.getAttribute( "converter" ) ) );
    }
  }

  @Test
  public void theOutputTypesBelongToThePlainFileHandler() throws Exception {
    for ( String ext : OUTPUTS.keySet() ) {
      Element handler = (Element) definitions().get( ext ).getParentNode().getParentNode();
      assertEquals( ext, RepositoryFileImportFileHandler.class.getName(), handler.getAttribute( "class" ) );
    }
  }
}
