/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.Test;

/** SVG logos (CWBA-1494): the allow-list sanitiser, the malicious set, and drawing as PNG. */
public class BrandSvgTest {

  static final String LOGO = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
    + "<!-- Created with Inkscape -->\n"
    + "<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" "
    + "xmlns:inkscape=\"http://www.inkscape.org/namespaces/inkscape\" "
    + "xmlns:sodipodi=\"http://sodipodi.sourceforge.net/DTD/sodipodi-0.dtd\" "
    + "width=\"128\" height=\"128\" viewBox=\"0 0 128 128\" inkscape:version=\"1.3\" class=\"logo\" data-x=\"1\">"
    + "<sodipodi:namedview pagecolor=\"#ffffff\"/>"
    + "<metadata><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"/></metadata>"
    + "<title>Acme</title>"
    + "<defs><linearGradient id=\"g\" x1=\"0\" y1=\"0\" x2=\"1\" y2=\"1\">"
    + "<stop offset=\"0\" stop-color=\"#3451d1\"/><stop offset=\"1\" stop-color=\"#8ea2ff\"/></linearGradient>"
    + "<linearGradient id=\"g2\" xlink:href=\"#g\"/>"
    + "<clipPath id=\"c\"><circle cx=\"64\" cy=\"64\" r=\"60\"/></clipPath></defs>"
    + "<g clip-path=\"url(#c)\" inkscape:label=\"Layer 1\">"
    + "<rect width=\"128\" height=\"128\" rx=\"24\" fill=\"url(#g)\"/>"
    + "<path d=\"M32 96 L64 32 L96 96 Z\" fill=\"#ffffff\" stroke=\"#1a1d3a\" stroke-width=\"4\"/>"
    + "<text x=\"64\" y=\"120\" font-family=\"Arial\" font-size=\"12\" text-anchor=\"middle\">Acme</text></g></svg>";

  static Path badSet() throws Exception {
    URL u = BrandSvgTest.class.getResource( "svg-bad" );
    return Paths.get( u.toURI() );
  }

  @Test
  public void aCleanLogoIsKeptAndRewritten() {
    BrandSvg.Result r = BrandSvg.sanitize( "logos/mark.svg", LOGO.getBytes( StandardCharsets.UTF_8 ) );
    assertTrue( String.valueOf( r.problems() ), r.ok() );
    String out = new String( r.bytes(), StandardCharsets.UTF_8 );
    assertTrue( out, out.startsWith( "<svg " ) && out.contains( " xmlns=\"http://www.w3.org/2000/svg\"" ) );
    // editor metadata, classes, comments and the XML declaration are gone
    for ( String gone : List.of( "inkscape", "sodipodi", "metadata", "rdf", "class=", "data-x", "<!--", "<?xml",
      "xlink" ) ) {
      assertFalse( gone + " in " + out, out.contains( gone ) );
    }
    // what draws is kept
    for ( String kept : List.of( "viewBox=\"0 0 128 128\"", "<linearGradient", "stop-color=\"#3451d1\"", "href=\"#g\"",
      "clip-path=\"url(#c)\"", "fill=\"url(#g)\"", "d=\"M32 96 L64 32 L96 96 Z\"", ">Acme</text>", "<title>Acme" ) ) {
      assertTrue( kept + " in " + out, out.contains( kept ) );
    }
  }

  @Test
  public void aRewrittenLogoIsStable() {
    byte[] once = BrandSvg.sanitize( "logos/mark.svg", LOGO.getBytes( StandardCharsets.UTF_8 ) ).bytes();
    BrandSvg.Result twice = BrandSvg.sanitize( "logos/mark.svg", once );
    assertTrue( twice.ok() );
    assertArrayEquals( once, twice.bytes() );
    assertTrue( BrandSvg.checkStored( "logos/mark.svg", once ).isEmpty() );
    // a stored file that this server didn't write is refused, even when it is harmless
    assertFalse( BrandSvg.checkStored( "logos/mark.svg", LOGO.getBytes( StandardCharsets.UTF_8 ) ).isEmpty() );
  }

  /** Every file of the malicious set is refused, with a problem for its path, and nothing is kept. */
  @Test
  public void theMaliciousSetIsRefused() throws Exception {
    List<String> names = new ArrayList<>();
    try ( Stream<Path> files = Files.list( badSet() ) ) {
      files.sorted().forEach( p -> names.add( p.getFileName().toString() ) );
    }
    assertTrue( names.size() >= 30 );
    List<String> accepted = new ArrayList<>();
    for ( String name : names ) {
      byte[] b = Files.readAllBytes( badSet().resolve( name ) );
      BrandSvg.Result r = BrandSvg.sanitize( "logos/" + name, b );
      if ( r.ok() || r.bytes() != null ) {
        accepted.add( name );
      } else {
        assertTrue( name, r.problems().stream().allMatch( p -> p.field().equals( "logos/" + name ) ) );
      }
    }
    assertEquals( "accepted from the malicious set", List.of(), accepted );
  }

  @Test
  public void theReasonsNameWhatIsWrong() throws Exception {
    assertEquals( "SVG_UNSAFE", rule( "script.svg" ) );
    assertEquals( "SVG_UNSAFE", rule( "xxe-file.svg" ) );
    assertEquals( "SVG_UNSAFE", rule( "billion-laughs.svg" ) );
    assertEquals( "SVG_TOO_COMPLEX", rule( "deep.svg" ) );
    assertEquals( "SVG_TOO_COMPLEX", rule( "many.svg" ) );
    assertEquals( "SVG_SIZE", rule( "no-size.svg" ) );
  }

  private static String rule( String name ) throws Exception {
    return BrandSvg.sanitize( "logos/x.svg", Files.readAllBytes( badSet().resolve( name ) ) ).problems().get( 0 )
      .rule();
  }

  @Test
  public void aLargeFileIsRefusedBeforeItIsRead() {
    byte[] big = new byte[ BrandSvg.MAX_BYTES + 1 ];
    assertEquals( "IMAGE_SIZE", BrandSvg.sanitize( "logos/x.svg", big ).problems().get( 0 ).rule() );
  }

  @Test
  public void itIsDrawnAsPng() throws Exception {
    byte[] svg = BrandSvg.sanitize( "logos/mark.svg", LOGO.getBytes( StandardCharsets.UTF_8 ) ).bytes();
    byte[] png = BrandSvg.toPng( svg, 256 );
    assertEquals( "png", BrandPack.type( png ) );
    BufferedImage img = ImageIO.read( new ByteArrayInputStream( png ) );
    assertEquals( 256, img.getWidth() );
    assertEquals( 256, img.getHeight() );
    // the gradient square is drawn: the centre is not transparent, a clipped corner is
    assertTrue( ( img.getRGB( 128, 100 ) >>> 24 ) > 0 );
    assertEquals( 0, img.getRGB( 1, 1 ) >>> 24 );
    // a wide word mark keeps its proportions
    byte[] wide = BrandSvg.sanitize( "logos/w.svg", ( "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 400 100\">"
      + "<rect width=\"400\" height=\"100\" fill=\"#000\"/></svg>" ).getBytes( StandardCharsets.UTF_8 ) ).bytes();
    BufferedImage w = ImageIO.read( new ByteArrayInputStream( BrandSvg.toPng( wide, 512 ) ) );
    assertEquals( 512, w.getWidth() );
    assertEquals( 128, w.getHeight() );
  }

  @Test
  public void svgIsKnownByItsBytes() {
    assertEquals( "svg", BrandPack.type( LOGO.getBytes( StandardCharsets.UTF_8 ) ) );
    assertEquals( "svg", BrandPack.type( "\ufeff  <svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(
      StandardCharsets.UTF_8 ) ) );
    assertEquals( "bin", BrandPack.type( "<html><body/></html>".getBytes( StandardCharsets.UTF_8 ) ) );
  }

  @Test
  public void nothingIsFetchedWhileChecking() throws Exception {
    // the XXE and external DTD files point at the network and the disk: they fail at the DOCTYPE, before any fetch
    for ( String name : List.of( "xxe-file.svg", "xxe-http.svg", "xinclude.svg" ) ) {
      try ( InputStream in = Files.newInputStream( badSet().resolve( name ) ) ) {
        BrandSvg.Result r = BrandSvg.sanitize( "logos/x.svg", in.readAllBytes() );
        assertNull( name, r.bytes() );
        assertFalse( name, r.problems().toString().contains( "root:" ) );
      }
    }
  }
}
