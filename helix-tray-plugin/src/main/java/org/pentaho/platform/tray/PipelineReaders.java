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
package org.pentaho.platform.tray;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Finds what a report, a CDA file or an action sequence reads from a transformation (CWDI-331). Such files need the
 * transformation's rows back, so they keep running in the server when pipelines move to Tray workers, until Tray can send
 * rows (CWDI-332).
 *
 * <p>Reads the file only: nothing is run, and nothing named in it is opened. XML is read without DTDs or external entities.
 */
public final class PipelineReaders {

  /** Where what a file reads comes from. */
  public enum State {
    /** A repository path; whether it exists is decided by the caller. */
    PATH,
    /** The transformation is kept inside the file itself. */
    INSIDE,
    /** The name is put together from parameters while it runs. */
    COMPUTED,
    /** A path on the server's disk, or an address. */
    OUTSIDE
  }

  /**
   * One thing a file reads.
   *
   * @param target the repository path, or the text as written for INSIDE, COMPUTED and OUTSIDE
   * @param rows   whether the file uses the rows (a report, a CDA query, an action sequence that passes the rows on)
   * @param job    whether it is a job rather than a transformation
   * @param via    for a report or dashboard reading through a CDA file: that file
   */
  public record Use( String target, State state, boolean rows, boolean job, String via ) {
  }

  static final int MAX_PART = 2 * 1024 * 1024;
  /** A report bundle with more entries, or more bytes unpacked, isn't checked. */
  static final int MAX_ENTRIES = 2_000;
  static final long MAX_UNPACKED = 50L * 1024 * 1024;

  /** A file too large to check: too big, too many entries, or too much once unpacked. */
  public static final class TooLarge extends RuntimeException {
    TooLarge( String why ) {
      super( why );
    }
  }
  private static final Pattern KETTLE_DS = Pattern.compile( "(^|.*/)datasources/kettle-ds\\d*\\.xml" );
  private static final Pattern CDA_DS = Pattern.compile( "(^|.*/)datasources/cda-ds\\d*\\.xml" );

  private PipelineReaders() {
  }

  /** The kinds of file looked at, by extension. */
  public static boolean looksAt( String path ) {
    String p = path.toLowerCase( Locale.ROOT );
    return p.endsWith( ".prpt" ) || p.endsWith( ".prpti" ) || p.endsWith( ".cda" ) || p.endsWith( ".xaction" );
  }

  /** What the file at {@code path} reads; empty when nothing. CDA files a report reads are listed with {@code via}. */
  public static List<Use> uses( String path, byte[] content ) {
    String p = path.toLowerCase( Locale.ROOT );
    try {
      if ( p.endsWith( ".prpt" ) || p.endsWith( ".prpti" ) ) {
        return report( path, content );
      }
      if ( p.endsWith( ".cda" ) ) {
        return cda( path, xml( content ) );
      }
      if ( p.endsWith( ".xaction" ) ) {
        return action( path, xml( content ) );
      }
    } catch ( TooLarge e ) {
      throw e;
    } catch ( Exception e ) {
      // A file that can't be read reads nothing we can tell; the scan lists it as unreadable.
      throw new IllegalArgumentException( "can't read " + path, e );
    }
    return List.of();
  }

  // ---------------------------------------------------------------- reports (.prpt, .prpti)

  /** A report bundle: its Kettle data sources, and the CDA files its CDA data sources name (with {@code via}). */
  static List<Use> report( String path, byte[] zip ) throws Exception {
    List<Use> out = new ArrayList<>();
    int entries = 0;
    long unpacked = 0;
    try ( ZipInputStream in = new ZipInputStream( new ByteArrayInputStream( zip ) ) ) {
      for ( ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry() ) {
        if ( ++entries > MAX_ENTRIES ) {
          throw new TooLarge( "more than " + MAX_ENTRIES + " entries" );
        }
        boolean kettle = KETTLE_DS.matcher( e.getName() ).matches();
        boolean cda = CDA_DS.matcher( e.getName() ).matches();
        if ( !kettle && !cda ) {
          // Skipping unpacks it all the same: count it.
          unpacked += skip( in, MAX_UNPACKED - unpacked );
          continue;
        }
        byte[] bytes = part( in );
        unpacked += bytes.length;
        if ( unpacked > MAX_UNPACKED ) {
          throw new TooLarge( "more than " + MAX_UNPACKED + " bytes unpacked" );
        }
        if ( kettle ) {
          Document d = xml( bytes );
          for ( Element q : elements( d, "query-file" ) ) {
            out.add( new Use( q.getAttribute( "filename" ), stateOf( resolve( path, q.getAttribute( "filename" ) ) ), true, false, null ) );
          }
          for ( Element q : elements( d, "query-repository" ) ) {
            String target = trimSlash( q.getAttribute( "directory" ) ) + "/" + q.getAttribute( "transformation" );
            out.add( new Use( target, computed( target ) ? State.COMPUTED : State.PATH, true, false, null ) );
          }
          for ( Element q : elements( d, "query-embedded" ) ) {
            out.add( new Use( q.getAttribute( "name" ), State.INSIDE, true, false, null ) );
          }
        } else {
          for ( Element c : elements( xml( bytes ), "config" ) ) {
            String file = c.getAttribute( "file" ).isEmpty() ? c.getAttribute( "path" ) : c.getAttribute( "file" );
            if ( !file.isEmpty() ) {
              out.add( new Use( resolveTarget( path, file ), State.PATH, true, false, "cda" ) );
            }
          }
        }
      }
    }
    return out.stream().map( u -> u.state() == State.PATH && u.via() == null ? new Use( resolveTarget( path, u.target() ), u.state(), true, false, null ) : u )
      .toList();
  }

  // ---------------------------------------------------------------- CDA

  static List<Use> cda( String path, Document d ) {
    List<Use> out = new ArrayList<>();
    for ( Element c : elements( d, "Connection" ) ) {
      String type = c.getAttribute( "type" ).toLowerCase( Locale.ROOT );
      if ( type.startsWith( "kettle" ) ) {
        String file = text( c, "KtrFile" );
        State s = stateOf( resolve( path, file ) );
        out.add( new Use( s == State.PATH ? resolveTarget( path, file ) : file, s, true, false, null ) );
      }
    }
    return out;
  }

  // ---------------------------------------------------------------- action sequences

  /**
   * An action sequence's Kettle components. It uses the rows when an action output is mapped from the component, or the
   * component names a step to take them from.
   */
  static List<Use> action( String path, Document d ) {
    List<Use> out = new ArrayList<>();
    for ( Element a : elements( d, "action-definition" ) ) {
      if ( !"KettleComponent".equals( text( a, "component-name" ).replaceAll( ".*\\.", "" ) ) ) {
        continue;
      }
      Element def = first( a, "component-definition" );
      boolean rows = !elements( a, "action-outputs" ).isEmpty() && hasChildElements( first( a, "action-outputs" ) )
        || def != null && ( !text( def, "importstep" ).isEmpty() || !text( def, "monitor-step" ).isEmpty() );
      String fromResources = null;
      boolean job = false;
      for ( String kind : List.of( "transformation-file", "job-file" ) ) {
        for ( Element r : elements( d, kind ) ) {
          String loc = text( r, "location" );
          if ( !loc.isEmpty() ) {
            fromResources = loc;
            job = kind.startsWith( "job" );
          }
        }
      }
      String target;
      State s;
      if ( def != null && ( !text( def, "transformation" ).isEmpty() || !text( def, "job" ).isEmpty() ) ) {
        job = text( def, "transformation" ).isEmpty();
        String name = job ? text( def, "job" ) : text( def, "transformation" );
        target = trimSlash( text( def, "directory" ) ) + "/" + name;
        s = computed( target ) ? State.COMPUTED : State.PATH;
      } else if ( fromResources != null ) {
        s = stateOf( resolve( path, fromResources ) );
        target = s == State.PATH ? resolveTarget( path, fromResources ) : fromResources;
      } else {
        continue;
      }
      out.add( new Use( target, s, rows && !job, job, null ) );
    }
    return out;
  }

  // ---------------------------------------------------------------- paths

  /** What a name in a file points to, relative to the file's folder. */
  static String resolve( String file, String name ) {
    return name == null ? "" : name.trim();
  }

  private static State stateOf( String name ) {
    if ( computed( name ) ) {
      return State.COMPUTED;
    }
    String n = name.toLowerCase( Locale.ROOT );
    if ( n.isEmpty() || n.contains( "://" ) || n.startsWith( "file:" ) || n.matches( "^[a-z]:[\\\\/].*" ) || n.startsWith( "\\\\" ) ) {
      return State.OUTSIDE;
    }
    return State.PATH;
  }

  private static boolean computed( String s ) {
    return s.contains( "${" ) || s.contains( "{" ) && s.contains( "}" ) || s.contains( "%%" );
  }

  /** A repository path for a name relative to the file's folder; {@code solution:} and leading slashes are the repository's root. */
  static String resolveTarget( String file, String name ) {
    String n = name.trim().replace( '\\', '/' );
    if ( n.startsWith( "solution:" ) ) {
      n = "/" + n.substring( "solution:".length() );
    }
    String base = n.startsWith( "/" ) ? "" : file.substring( 0, Math.max( 0, file.lastIndexOf( '/' ) ) );
    List<String> parts = new ArrayList<>();
    for ( String s : ( base + "/" + n ).split( "/" ) ) {
      if ( s.isEmpty() || s.equals( "." ) ) {
        continue;
      }
      if ( s.equals( ".." ) ) {
        if ( !parts.isEmpty() ) {
          parts.remove( parts.size() - 1 );
        }
      } else {
        parts.add( s );
      }
    }
    return "/" + String.join( "/", parts );
  }

  private static String trimSlash( String s ) {
    return s == null ? "" : s.replaceAll( "/+$", "" );
  }

  // ---------------------------------------------------------------- XML

  /** Reads and drops an entry; throws when it goes past {@code left} bytes. */
  private static long skip( InputStream in, long left ) throws IOException {
    byte[] buf = new byte[ 64 * 1024 ];
    long n = 0;
    for ( int r; ( r = in.read( buf ) ) > 0; ) {
      n += r;
      if ( n > left ) {
        throw new TooLarge( "more than " + MAX_UNPACKED + " bytes unpacked" );
      }
    }
    return n;
  }

  private static byte[] part( InputStream in ) throws IOException {
    byte[] b = in.readNBytes( MAX_PART + 1 );
    if ( b.length > MAX_PART ) {
      throw new TooLarge( "a part of the report is larger than " + MAX_PART + " bytes" );
    }
    return b;
  }

  static Document xml( byte[] bytes ) throws Exception {
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    f.setFeature( "http://xml.org/sax/features/external-general-entities", false );
    f.setFeature( "http://xml.org/sax/features/external-parameter-entities", false );
    f.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
    f.setXIncludeAware( false );
    f.setExpandEntityReferences( false );
    f.setNamespaceAware( true );
    var b = f.newDocumentBuilder();
    b.setErrorHandler( null );
    return b.parse( new ByteArrayInputStream( bytes ) );
  }

  /** Elements of this local name, whatever their namespace. */
  private static List<Element> elements( Node root, String localName ) {
    List<Element> out = new ArrayList<>();
    NodeList all = root instanceof Document d ? d.getElementsByTagNameNS( "*", localName ) : ( (Element) root ).getElementsByTagNameNS( "*", localName );
    for ( int i = 0; i < all.getLength(); i++ ) {
      out.add( (Element) all.item( i ) );
    }
    return out;
  }

  private static Element first( Element parent, String localName ) {
    List<Element> e = elements( parent, localName );
    return e.isEmpty() ? null : e.get( 0 );
  }

  private static String text( Element parent, String localName ) {
    Element e = first( parent, localName );
    return e == null || e.getTextContent() == null ? "" : e.getTextContent().trim();
  }

  private static boolean hasChildElements( Element e ) {
    for ( Node c = e == null ? null : e.getFirstChild(); c != null; c = c.getNextSibling() ) {
      if ( c.getNodeType() == Node.ELEMENT_NODE ) {
        return true;
      }
    }
    return false;
  }
}
