/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.grants;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.pentaho.helix.grants.GrantScope;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Works out a run grant's scope from the run's pipelines (CWBA-624d): the .ktr and .kjb files the run will execute,
 * sub-pipelines included (the submitter passes them all). One hook per kind of connection; this class has the one for
 * connector JDBC connections, and other kinds register theirs ({@link #register}), as vfsc:// does (CWBA-741).
 *
 * <p>A JDBC connection is a {@code <connection>} of a connector's type ({@code CONNECTOR_…}). It is covered for reading
 * when only steps that read use it (Table input, Database lookup, Database join), and for writing otherwise. A
 * connection named by a variable can't be worked out here: it becomes an "ask", and a call for it is refused.
 */
public final class GrantScans {

  /** Finds the connections of one kind in a pipeline. */
  public interface Hook {
    void scan( Document pipeline, Consumer<GrantScope.Entry> entries, Consumer<String> asks );
  }

  /** Step types that only read through their connection. */
  static final Set<String> READ_ONLY_STEPS = Set.of( "TableInput", "DBLookup", "DBJoin" );
  static final String CONNECTOR_TYPE = "CONNECTOR_";

  /** The "Connector input" and "Connector output" steps of native connectors (CWBA-624e), and what they need. */
  static final Map<String, GrantScope.Access> NATIVE_STEPS = Map.of( "HelixConnectorInput", GrantScope.Access.READ,
    "HelixConnectorOutput", GrantScope.Access.WRITE );

  private static final List<Hook> HOOKS = new CopyOnWriteArrayList<>( List.of( GrantScans::jdbc,
    GrantScans::nativeSteps, GrantScans::vfsc ) );

  private GrantScans() {
  }

  /** Adds a hook for another kind of connection. */
  public static void register( Hook hook ) {
    HOOKS.add( hook );
  }

  public static void unregister( Hook hook ) {
    HOOKS.remove( hook );
  }

  /** The scope of a run whose pipelines are {@code pipelinesXml}. A pipeline that can't be read is an "ask". */
  public static GrantScope scan( Collection<String> pipelinesXml ) {
    Map<String, GrantScope.Entry> entries = new HashMap<>();
    Set<String> asks = new LinkedHashSet<>();
    for ( String xml : pipelinesXml ) {
      Document doc;
      try {
        doc = parse( xml );
      } catch ( Exception e ) {
        asks.add( "a pipeline that can't be read" );
        continue;
      }
      for ( Hook h : HOOKS ) {
        h.scan( doc, e -> entries.merge( e.kind().id() + "/" + e.name(), e,
          ( a, b ) -> a.access() == GrantScope.Access.WRITE ? a : b ), asks::add );
      }
    }
    return GrantScope.of( new ArrayList<>( entries.values() ), new ArrayList<>( asks ) );
  }

  static Document parse( String xml ) throws Exception {
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
    f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    f.setFeature( "http://xml.org/sax/features/external-general-entities", false );
    f.setFeature( "http://xml.org/sax/features/external-parameter-entities", false );
    f.setXIncludeAware( false );
    f.setExpandEntityReferences( false );
    DocumentBuilder b = f.newDocumentBuilder();
    return b.parse( new InputSource( new StringReader( xml ) ) );
  }

  /** Native connections, by the steps that read or write through them. */
  static void nativeSteps( Document doc, Consumer<GrantScope.Entry> entries, Consumer<String> asks ) {
    NodeList steps = doc.getDocumentElement().getElementsByTagName( "step" );
    for ( int i = 0; i < steps.getLength(); i++ ) {
      Element s = (Element) steps.item( i );
      GrantScope.Access a = NATIVE_STEPS.get( child( s, "type" ) );
      String used = child( s, "connector_connection" );
      if ( used == null ) {
        // saved before CWBA-624f
        used = child( s, "connection" );
      }
      if ( a == null || used == null || used.isBlank() ) {
        continue;
      }
      if ( used.contains( "${" ) || used.contains( "%%" ) ) {
        asks.accept( "the connection of the step " + child( s, "name" ) + " is named by a variable" );
        continue;
      }
      entries.accept( new GrantScope.Entry( GrantScope.Kind.NATIVE, used, a ) );
    }
  }

  /** Connector JDBC connections, and whether the steps that use them only read. */
  static void jdbc( Document doc, Consumer<GrantScope.Entry> entries, Consumer<String> asks ) {
    Set<String> connectors = new LinkedHashSet<>();
    NodeList connections = doc.getDocumentElement().getElementsByTagName( "connection" );
    for ( int i = 0; i < connections.getLength(); i++ ) {
      Element c = (Element) connections.item( i );
      String type = child( c, "type" );
      String name = child( c, "name" );
      if ( type != null && type.startsWith( CONNECTOR_TYPE ) && name != null && !name.isBlank() ) {
        connectors.add( name );
      }
    }
    Map<String, GrantScope.Access> access = new HashMap<>();
    NodeList steps = doc.getDocumentElement().getElementsByTagName( "step" );
    for ( int i = 0; i < steps.getLength(); i++ ) {
      Element s = (Element) steps.item( i );
      String used = child( s, "connection" );
      if ( used == null || used.isBlank() ) {
        continue;
      }
      if ( used.contains( "${" ) || used.contains( "%%" ) ) {
        asks.accept( "the connection of the step " + child( s, "name" ) + " is named by a variable" );
        continue;
      }
      if ( connectors.contains( used ) ) {
        GrantScope.Access a = READ_ONLY_STEPS.contains( child( s, "type" ) ) ? GrantScope.Access.READ : GrantScope.Access.WRITE;
        access.merge( used, a, ( x, y ) -> x == GrantScope.Access.WRITE ? x : y );
      }
    }
    // job entries (SQL, table exists, …) use connections too: writing, to be safe
    NodeList jobEntries = doc.getDocumentElement().getElementsByTagName( "entry" );
    for ( int i = 0; i < jobEntries.getLength(); i++ ) {
      String used = child( (Element) jobEntries.item( i ), "connection" );
      if ( used != null && connectors.contains( used ) ) {
        access.put( used, GrantScope.Access.WRITE );
      }
    }
    access.forEach( ( name, a ) -> entries.accept( new GrantScope.Entry( GrantScope.Kind.JDBC, name, a ) ) );
  }

  /** Step types that only read the files they name. */
  static final Set<String> READ_ONLY_FILE_STEPS = Set.of( "TextFileInput", "CsvInput", "ExcelInput", "JsonInput",
    "getXMLData", "GetFileNames", "GetFilesRowsCount", "LoadFileInput", "FixedInput", "PropertyInput", "AccessInput",
    "XBaseInput", "YamlInput", "ParquetInput", "AvroInput", "OrcInput", "SASInput" );
  static final String VFSC = "vfsc://";

  /**
   * VFS connections (vfsc://, CWBA-741): every {@code vfsc://<connection>/…} in the pipeline. Covered for reading when
   * only steps that read files name it, and for writing otherwise (job entries included). A connection named by a
   * variable ({@code vfsc://${…}}) is an "ask".
   */
  static void vfsc( Document doc, Consumer<GrantScope.Entry> entries, Consumer<String> asks ) {
    Map<String, GrantScope.Access> access = new HashMap<>();
    vfscIn( doc.getDocumentElement(), null, access, asks );
    access.forEach( ( name, a ) -> entries.accept( new GrantScope.Entry( GrantScope.Kind.VFS, name, a ) ) );
  }

  private static void vfscIn( Node n, GrantScope.Access in, Map<String, GrantScope.Access> access,
                              Consumer<String> asks ) {
    GrantScope.Access here = in;
    if ( n instanceof Element e && ( "step".equals( e.getTagName() ) || "entry".equals( e.getTagName() ) ) ) {
      here = "step".equals( e.getTagName() ) && READ_ONLY_FILE_STEPS.contains( child( e, "type" ) )
        ? GrantScope.Access.READ : GrantScope.Access.WRITE;
    }
    if ( n.getNodeType() == Node.TEXT_NODE || n.getNodeType() == Node.CDATA_SECTION_NODE ) {
      String t = n.getNodeValue();
      for ( int i = t == null ? -1 : t.indexOf( VFSC ); i >= 0; i = t.indexOf( VFSC, i + VFSC.length() ) ) {
        int from = i + VFSC.length();
        int to = from;
        while ( to < t.length() && t.charAt( to ) != '/' && t.charAt( to ) != ';' && !Character.isWhitespace( t.charAt( to ) ) ) {
          to++;
        }
        String name = t.substring( from, to );
        if ( name.contains( "${" ) || name.contains( "%%" ) ) {
          asks.accept( "a vfsc:// connection is named by a variable" );
          continue;
        }
        // the address carries the name URL-encoded (vfsc://Sales%20Lake/…), the worker asks for it decoded
        name = decoded( name );
        if ( name == null ) {
          asks.accept( "a vfsc:// address can't be read: " + t.substring( from, to ) );
        } else if ( !name.isBlank() ) {
          GrantScope.Access a = here == null ? GrantScope.Access.WRITE : here;
          access.merge( name, a, ( x, y ) -> x == GrantScope.Access.WRITE ? x : y );
        }
      }
    }
    for ( Node c = n.getFirstChild(); c != null; c = c.getNextSibling() ) {
      vfscIn( c, here, access, asks );
    }
  }

  /** A connection name with its %XX escapes decoded as UTF-8 ("+" stays as it is), or null when they are malformed. */
  static String decoded( String name ) {
    if ( name.indexOf( '%' ) < 0 ) {
      return name;
    }
    try {
      return java.net.URLDecoder.decode( name.replace( "+", "%2B" ), java.nio.charset.StandardCharsets.UTF_8 );
    } catch ( IllegalArgumentException e ) {
      return null;
    }
  }

  private static String child( Element e, String tag ) {
    for ( Node n = e.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( n instanceof Element c && tag.equals( c.getTagName() ) ) {
        return c.getTextContent() == null ? null : c.getTextContent().trim();
      }
    }
    return null;
  }
}
