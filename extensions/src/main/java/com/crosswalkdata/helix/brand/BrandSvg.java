/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.github.weisj.jsvg.SVGDocument;
import com.github.weisj.jsvg.attributes.ViewBox;
import com.github.weisj.jsvg.geometry.size.FloatSize;
import com.github.weisj.jsvg.parser.SVGLoader;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/**
 * SVG logos (CWBA-1494). An uploaded SVG is parsed with a locked-down XML parser (no DTD, no entities, no external
 * anything) and written again from an allow-list: shapes, groups, gradients, clip paths and plain text, with their
 * geometry and paint attributes. Anything that can run script, load something or style the page is refused, and the
 * file with it: script, foreignObject, image, use, a, style (element and attribute), animation, filters, event
 * handlers, any link that is not {@code #id}, {@code url(...)} that is not {@code url(#id)}. Editor metadata in other
 * namespaces (Inkscape, Illustrator) is dropped. The stored file is the rewritten one.
 * <p>
 * Served with the brand files' sandbox CSP and nosniff. Where an SVG can't go (e-mail, PDF, Keycloak, favicons), it is
 * drawn as PNG on the server ({@link #toPng}) from the rewritten file, with no resource loading.
 */
public final class BrandSvg {

  public static final int MAX_BYTES = BrandImages.MAX_BYTES;
  static final int MAX_ELEMENTS = 5000;
  static final int MAX_DEPTH = 32;
  static final int MAX_VALUE = 64 * 1024;
  /** The longest side of a PNG drawn from an SVG. */
  public static final int PNG_SIDE = 512;

  static final String SVG_NS = "http://www.w3.org/2000/svg";
  static final String XLINK_NS = "http://www.w3.org/1999/xlink";

  /** What an SVG logo may contain. */
  static final Set<String> ELEMENTS = Set.of( "svg", "g", "defs", "title", "desc", "path", "rect", "circle", "ellipse",
    "line", "polyline", "polygon", "linearGradient", "radialGradient", "stop", "clipPath", "text", "tspan" );

  static final Set<String> ATTRIBUTES = Set.of(
    // structure and geometry
    "id", "viewBox", "preserveAspectRatio", "width", "height", "x", "y", "x1", "y1", "x2", "y2", "cx", "cy", "r", "rx",
    "ry", "fx", "fy", "d", "points", "transform", "version", "dx", "dy", "rotate", "textLength", "lengthAdjust",
    // paint
    "fill", "fill-opacity", "fill-rule", "stroke", "stroke-width", "stroke-opacity", "stroke-linecap",
    "stroke-linejoin", "stroke-miterlimit", "stroke-dasharray", "stroke-dashoffset", "opacity", "clip-path",
    "clip-rule", "color", "display", "visibility", "shape-rendering", "vector-effect",
    // gradients
    "offset", "stop-color", "stop-opacity", "gradientUnits", "gradientTransform", "spreadMethod", "clipPathUnits",
    "href",
    // text (font names only; no font files)
    "font-family", "font-size", "font-weight", "font-style", "text-anchor", "dominant-baseline", "letter-spacing",
    "word-spacing", "text-decoration" );

  /** Refused outright, wherever they are: they run script, load something or style the page. */
  static final Set<String> REFUSED = Set.of( "script", "foreignobject", "image", "use", "a", "style", "iframe",
    "embed", "object", "animate", "animatemotion", "animatetransform", "animatecolor", "set", "handler", "listener",
    "feimage", "filter", "pattern", "mask", "marker", "symbol", "switch", "font", "font-face", "font-face-uri",
    "cursor", "view", "audio", "video", "canvas", "html", "body", "link", "meta", "base" );

  private static final Pattern LOCAL_REF = Pattern.compile( "#[A-Za-z_][A-Za-z0-9_.:-]{0,127}" );
  private static final Pattern URL_FN = Pattern.compile( "url\\s*\\(", Pattern.CASE_INSENSITIVE );
  private static final Pattern LOCAL_URL = Pattern.compile( "url\\(\\s*#[A-Za-z_][A-Za-z0-9_.:-]{0,127}\\s*\\)" );
  private static final Pattern BAD_VALUE = Pattern.compile( "javascript:|vbscript:|data:|expression\\(|@import|[<>]",
    Pattern.CASE_INSENSITIVE );

  /** The rewritten SVG or the problems. */
  public record Result( byte[] bytes, List<BrandProblem> problems ) {
    public boolean ok() {
      return problems.isEmpty();
    }
  }

  private BrandSvg() {
  }

  /** True when the bytes are an XML document whose root may be an SVG (checked fully by {@link #sanitize}). */
  static boolean looksLikeSvg( byte[] b ) {
    int i = 0;
    if ( b.length >= 3 && ( b[ 0 ] & 0xff ) == 0xef && ( b[ 1 ] & 0xff ) == 0xbb && ( b[ 2 ] & 0xff ) == 0xbf ) {
      i = 3;
    }
    while ( i < b.length && ( b[ i ] == ' ' || b[ i ] == '\t' || b[ i ] == '\r' || b[ i ] == '\n' ) ) {
      i++;
    }
    String head = new String( b, i, Math.min( 256, b.length - i ), StandardCharsets.ISO_8859_1 );
    return head.startsWith( "<?xml" ) || head.startsWith( "<svg" ) || head.startsWith( "<!--" )
      || head.startsWith( "<!DOCTYPE svg" );
  }

  /** Checks an uploaded or imported SVG and writes it again from the allow-list. */
  public static Result sanitize( String path, byte[] bytes ) {
    List<BrandProblem> problems = new ArrayList<>();
    if ( bytes.length > MAX_BYTES ) {
      problems.add( BrandProblem.of( path, "IMAGE_SIZE", path + " is larger than 512 KB" ) );
      return new Result( null, problems );
    }
    Document doc;
    try {
      doc = parse( bytes );
    } catch ( Exception e ) {
      problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + " is not an SVG this server accepts (no DOCTYPE or "
        + "entities, well-formed XML)" ) );
      return new Result( null, problems );
    }
    Element root = doc.getDocumentElement();
    if ( !"svg".equals( root.getLocalName() ) || !SVG_NS.equals( root.getNamespaceURI() ) ) {
      problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + " is not an SVG image (the root must be <svg> in the "
        + "SVG namespace)" ) );
      return new Result( null, problems );
    }
    Document out;
    try {
      out = newBuilder().newDocument();
    } catch ( Exception e ) {
      throw new IllegalStateException( e );
    }
    int[] count = { 0 };
    Element clean = copy( root, out, path, problems, count, 0 );
    if ( !problems.isEmpty() ) {
      return new Result( null, problems );
    }
    out.appendChild( clean );
    if ( !clean.hasAttribute( "viewBox" ) && !( number( clean.getAttribute( "width" ) )
      && number( clean.getAttribute( "height" ) ) ) ) {
      problems.add( BrandProblem.of( path, "SVG_SIZE", path + " needs a viewBox (or a width and height in pixels)" ) );
      return new Result( null, problems );
    }
    byte[] written;
    try {
      written = write( out );
    } catch ( Exception e ) {
      problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + " can't be written again" ) );
      return new Result( null, problems );
    }
    // it must draw: a file the renderer can't read is of no use for e-mail, PDF or Keycloak
    try {
      toPng( written, 16 );
    } catch ( RuntimeException | IOException e ) {
      problems.add( BrandProblem.of( path, "IMAGE_DECODE", path + " can't be drawn" ) );
      return new Result( null, problems );
    }
    return new Result( written, problems );
  }

  /** A stored SVG must come out of {@link #sanitize} unchanged: anything else was not written by this server. */
  public static List<BrandProblem> checkStored( String path, byte[] bytes ) {
    Result r = sanitize( path, bytes );
    if ( !r.ok() ) {
      return r.problems();
    }
    if ( !java.util.Arrays.equals( r.bytes(), bytes ) ) {
      return List.of( BrandProblem.of( path, "SVG_UNSAFE", path + " was not written by this server's SVG check" ) );
    }
    return List.of();
  }

  private static Element copy( Element in, Document out, String path, List<BrandProblem> problems, int[] count,
                               int depth ) {
    if ( ++count[ 0 ] > MAX_ELEMENTS || depth > MAX_DEPTH ) {
      if ( problems.stream().noneMatch( p -> "SVG_TOO_COMPLEX".equals( p.rule() ) ) ) {
        problems.add( BrandProblem.of( path, "SVG_TOO_COMPLEX", path + " has more than " + MAX_ELEMENTS
          + " elements or is nested deeper than " + MAX_DEPTH ) );
      }
      return null;
    }
    String name = in.getLocalName();
    Element e = out.createElementNS( SVG_NS, name );
    NamedNodeMap attrs = in.getAttributes();
    for ( int i = 0; i < attrs.getLength(); i++ ) {
      Attr a = (Attr) attrs.item( i );
      String ns = a.getNamespaceURI();
      String local = a.getLocalName() == null ? a.getName() : a.getLocalName();
      String value = a.getValue();
      if ( XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals( ns ) ) {
        continue; // namespace declarations are written again as needed
      }
      if ( local.toLowerCase( Locale.ROOT ).startsWith( "on" ) ) {
        problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + ": <" + name + "> has an event handler ("
          + local + ")" ) );
        continue;
      }
      if ( "style".equals( local ) && ns == null ) {
        problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + ": style attributes are not allowed; use "
          + "presentation attributes such as fill" ) );
        continue;
      }
      boolean href = "href".equals( local ) && ( ns == null || XLINK_NS.equals( ns ) );
      if ( href ) {
        if ( !LOCAL_REF.matcher( value.trim() ).matches() ) {
          problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + ": <" + name + "> links outside the image" ) );
          continue;
        }
        e.setAttributeNS( null, "href", value.trim() );
        continue;
      }
      if ( ns != null && !ns.isEmpty() ) {
        continue; // editor metadata (inkscape:, sodipodi:, xml:space ...)
      }
      if ( !ATTRIBUTES.contains( local ) ) {
        continue; // harmless but not needed (class, data-*, ...)
      }
      if ( value.length() > MAX_VALUE ) {
        problems.add( BrandProblem.of( path, "SVG_TOO_COMPLEX", path + ": an attribute value is too long" ) );
        continue;
      }
      String squashed = value.replaceAll( "\\s+", "" );
      if ( BAD_VALUE.matcher( squashed ).find() ) {
        problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + ": <" + name + " " + local + "> has a value that "
          + "is not allowed" ) );
        continue;
      }
      if ( URL_FN.matcher( value ).find() && !onlyLocalUrls( value ) ) {
        problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + ": <" + name + " " + local + "> refers to "
          + "something outside the image" ) );
        continue;
      }
      e.setAttributeNS( null, local, value );
    }
    for ( Node c = in.getFirstChild(); c != null; c = c.getNextSibling() ) {
      switch ( c.getNodeType() ) {
        case Node.ELEMENT_NODE:
          String cns = c.getNamespaceURI();
          String cl = c.getLocalName();
          if ( cl != null && REFUSED.contains( cl.toLowerCase( Locale.ROOT ) ) ) {
            problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + ": <" + cl + "> is not allowed in a logo" ) );
            break;
          }
          if ( !SVG_NS.equals( cns ) ) {
            if ( hasRefused( (Element) c ) ) {
              problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + ": an element from another namespace holds "
                + "something that is not allowed" ) );
            }
            break; // editor metadata (sodipodi:namedview, metadata with RDF ...)
          }
          if ( "metadata".equals( cl ) ) {
            if ( hasRefused( (Element) c ) ) {
              problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + ": <metadata> holds something that is not "
                + "allowed" ) );
            }
            break; // dropped
          }
          if ( !ELEMENTS.contains( cl ) ) {
            problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + ": <" + cl + "> is not allowed in a logo" ) );
            break;
          }
          Element child = copy( (Element) c, out, path, problems, count, depth + 1 );
          if ( child != null ) {
            e.appendChild( child );
          }
          break;
        case Node.TEXT_NODE:
        case Node.CDATA_SECTION_NODE:
          if ( "text".equals( name ) || "tspan".equals( name ) || "title".equals( name ) || "desc".equals( name ) ) {
            e.appendChild( out.createTextNode( c.getNodeValue() ) );
          }
          break;
        case Node.ENTITY_REFERENCE_NODE:
          problems.add( BrandProblem.of( path, "SVG_UNSAFE", path + ": entities are not allowed" ) );
          break;
        default:
          break; // comments, processing instructions
      }
    }
    return e;
  }

  /** Namespaces whose elements are never editor metadata: they include, transform or render something. */
  static final Set<String> ACTIVE_NS = Set.of( "http://www.w3.org/2001/XInclude", "http://www.w3.org/1999/xhtml",
    "http://www.w3.org/1999/XSL/Transform", "http://www.w3.org/1999/xlink" );

  private static boolean hasRefused( Element e ) {
    if ( ACTIVE_NS.contains( e.getNamespaceURI() ) ) {
      return true;
    }
    String l = e.getLocalName();
    if ( l != null && REFUSED.contains( l.toLowerCase( Locale.ROOT ) ) && ( SVG_NS.equals( e.getNamespaceURI() )
      || "http://www.w3.org/1999/xhtml".equals( e.getNamespaceURI() ) ) ) {
      return true;
    }
    for ( Node c = e.getFirstChild(); c != null; c = c.getNextSibling() ) {
      if ( c.getNodeType() == Node.ELEMENT_NODE && hasRefused( (Element) c ) ) {
        return true;
      }
    }
    return false;
  }

  private static boolean onlyLocalUrls( String value ) {
    return !URL_FN.matcher( LOCAL_URL.matcher( value ).replaceAll( "" ) ).find();
  }

  private static boolean number( String v ) {
    return v != null && v.matches( "\\d{1,5}(\\.\\d+)?(px)?" );
  }

  static DocumentBuilder newBuilder() throws Exception {
    // the JDK's own parser, whatever XML library is on the class path: every feature below is known to it
    DocumentBuilderFactory f = DocumentBuilderFactory.newDefaultInstance();
    f.setNamespaceAware( true );
    f.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
    f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    f.setFeature( "http://xml.org/sax/features/external-general-entities", false );
    f.setFeature( "http://xml.org/sax/features/external-parameter-entities", false );
    f.setFeature( "http://apache.org/xml/features/nonvalidating/load-external-dtd", false );
    f.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    f.setAttribute( XMLConstants.ACCESS_EXTERNAL_SCHEMA, "" );
    f.setXIncludeAware( false );
    f.setExpandEntityReferences( false );
    DocumentBuilder b = f.newDocumentBuilder();
    b.setEntityResolver( ( publicId, systemId ) -> {
      throw new IOException( "external entities are not allowed" );
    } );
    b.setErrorHandler( null );
    return b;
  }

  private static Document parse( byte[] bytes ) throws Exception {
    DocumentBuilder b = newBuilder();
    return b.parse( new InputSource( new ByteArrayInputStream( bytes ) ) );
  }

  private static byte[] write( Document doc ) throws Exception {
    TransformerFactory tf = TransformerFactory.newDefaultInstance();
    tf.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    tf.setAttribute( XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "" );
    Transformer t = tf.newTransformer();
    t.setOutputProperty( OutputKeys.OMIT_XML_DECLARATION, "yes" );
    t.setOutputProperty( OutputKeys.ENCODING, "UTF-8" );
    t.setOutputProperty( OutputKeys.INDENT, "no" );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    t.transform( new DOMSource( doc ), new StreamResult( out ) );
    return out.toByteArray();
  }

  /**
   * Draws an SVG this server wrote ({@link #sanitize}) as PNG, the longest side {@code side} pixels, keeping its
   * proportions and transparency.
   */
  public static byte[] toPng( byte[] svg, int side ) throws IOException {
    SVGDocument doc = new SVGLoader().load( new ByteArrayInputStream( svg ) );
    if ( doc == null ) {
      throw new IOException( "not an SVG" );
    }
    FloatSize size = doc.size();
    double w = size.width > 0 ? size.width : side;
    double h = size.height > 0 ? size.height : side;
    double scale = side / Math.max( w, h );
    int pw = Math.max( 1, (int) Math.round( w * scale ) );
    int ph = Math.max( 1, (int) Math.round( h * scale ) );
    BufferedImage image = new BufferedImage( pw, ph, BufferedImage.TYPE_INT_ARGB );
    Graphics2D g = image.createGraphics();
    try {
      g.setRenderingHint( RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON );
      g.setRenderingHint( RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE );
      doc.render( (java.awt.Component) null, g, new ViewBox( 0, 0, pw, ph ) );
    } finally {
      g.dispose();
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write( image, "png", out );
    return out.toByteArray();
  }
}
