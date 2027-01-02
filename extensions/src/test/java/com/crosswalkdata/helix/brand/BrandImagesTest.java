/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Random;
import javax.imageio.ImageIO;
import org.junit.Test;

/** Uploaded and imported images (CWBA-1481): type by bytes, size, pixels before decoding, PNG re-encoding. */
public class BrandImagesTest {

  static byte[] png( int w, int h ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write( new BufferedImage( w, h, BufferedImage.TYPE_INT_ARGB ), "png", out );
    return out.toByteArray();
  }

  static byte[] sample( String path ) throws Exception {
    return Files.readAllBytes( BrandContractTest.SAMPLES.resolve( "acme-analytics" ).resolve( path ) );
  }

  static String rule( BrandImages.Result r ) {
    assertFalse( r.ok() );
    assertNull( r.bytes() );
    return r.problems().get( 0 ).rule();
  }

  static String rule( String path, byte[] bytes ) {
    return rule( BrandImages.accept( path, bytes ) );
  }

  @Test
  public void pngAndJpegAreStoredAsPngOfTheSameSize() throws Exception {
    for ( String path : new String[] { "logos/mark.png", "logos/pdf.jpg", "signin/panel.jpg" } ) {
      byte[] in = sample( path );
      BrandImages.Result r = BrandImages.accept( path, in );
      assertTrue( path + " " + r.problems(), r.ok() );
      assertEquals( "png", BrandPack.type( r.bytes() ) );
      BufferedImage a = ImageIO.read( new ByteArrayInputStream( in ) );
      BufferedImage b = ImageIO.read( new ByteArrayInputStream( r.bytes() ) );
      assertEquals( a.getWidth() + "x" + a.getHeight(), b.getWidth() + "x" + b.getHeight() );
    }
  }

  @Test
  public void metadataAndHiddenBytesAreDropped() throws Exception {
    byte[] clean = png( 64, 64 );
    // a tEXt chunk before IEND would need a CRC; bytes after IEND are the usual hiding place
    byte[] hidden = "<script>alert(1)</script>".getBytes( StandardCharsets.US_ASCII );
    byte[] tampered = Arrays.copyOf( clean, clean.length + hidden.length );
    System.arraycopy( hidden, 0, tampered, clean.length, hidden.length );
    BrandImages.Result r = BrandImages.accept( "logos/mark.png", tampered );
    assertTrue( r.problems().toString(), r.ok() );
    assertFalse( new String( r.bytes(), StandardCharsets.ISO_8859_1 ).contains( "script" ) );
    // JPEG comments and EXIF go too
    byte[] jpeg = sample( "logos/pdf.jpg" );
    byte[] withComment = new byte[ jpeg.length + 20 ];
    withComment[ 0 ] = (byte) 0xff;
    withComment[ 1 ] = (byte) 0xd8;
    byte[] com = { (byte) 0xff, (byte) 0xfe, 0, 18, 'S', 'E', 'C', 'R', 'E', 'T', '-', 'I', 'N', '-', 'J', 'P', 'E', 'G', '!', '!' };
    System.arraycopy( com, 0, withComment, 2, com.length );
    System.arraycopy( jpeg, 2, withComment, 22, jpeg.length - 2 );
    BrandImages.Result j = BrandImages.accept( "logos/pdf.jpg", withComment );
    assertTrue( j.problems().toString(), j.ok() );
    assertFalse( new String( j.bytes(), StandardCharsets.ISO_8859_1 ).contains( "SECRET" ) );
  }

  @Test
  public void theTypeComesFromTheBytesNotTheName() throws Exception {
    byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes( StandardCharsets.UTF_8 );
    assertEquals( "IMAGE_TYPE", rule( "logos/mark.png", svg ) );
    assertEquals( "IMAGE_TYPE", rule( "logos/mark.png", "<html><body>x</body></html>".getBytes( StandardCharsets.UTF_8 ) ) );
    assertEquals( "IMAGE_TYPE", rule( "logos/mark.png", "GIF89a\1\0\1\0".getBytes( StandardCharsets.ISO_8859_1 ) ) );
    assertEquals( "IMAGE_TYPE", rule( "logos/mark.png", new byte[ 0 ] ) );
    // a JPEG named .png is fine: it is stored as PNG anyway
    assertTrue( BrandImages.accept( "logos/mark.png", sample( "logos/pdf.jpg" ) ).ok() );
  }

  @Test
  public void largerThan512KbIsRefusedBeforeReading() throws Exception {
    byte[] big = new byte[ BrandImages.MAX_BYTES + 1 ];
    new Random( 1 ).nextBytes( big );
    System.arraycopy( png( 1, 1 ), 0, big, 0, 8 );
    assertEquals( "IMAGE_SIZE", rule( "logos/mark.png", big ) );
  }

  @Test
  public void morePixelsThanAllowedAreRefusedBeforeDecoding() throws Exception {
    // small files, large pictures: the header is read, the pixels never are
    byte[] wide = png( 2049, 1 );
    byte[] tall = png( 1, 4000 );
    assertTrue( wide.length < 10_000 && tall.length < 10_000 );
    assertEquals( "IMAGE_PIXELS", rule( "logos/mark.png", wide ) );
    assertEquals( "IMAGE_PIXELS", rule( "logos/mark.png", tall ) );
    assertTrue( BrandImages.accept( "logos/mark.png", png( 2048, 2 ) ).ok() );
  }

  @Test
  public void aBrokenImageIsRefused() throws Exception {
    byte[] ok = png( 64, 64 );
    byte[] cut = Arrays.copyOf( ok, 40 );
    assertEquals( "IMAGE_DECODE", rule( "logos/mark.png", cut ) );
    byte[] garbage = new byte[ 2000 ];
    new Random( 2 ).nextBytes( garbage );
    System.arraycopy( ok, 0, garbage, 0, 8 );
    assertEquals( "IMAGE_DECODE", rule( "logos/mark.png", garbage ) );
  }

  @Test
  public void fontsAreCheckedAsWoff2AndIcoByItsBytes() throws Exception {
    assertEquals( "FONT_INVALID", rule( "fonts/acme.woff2", "wOF2xxxx".getBytes( StandardCharsets.ISO_8859_1 ) ) );
    assertTrue( BrandImages.accept( "fonts/acme.woff2", BrandFontTest.font() ).ok() );
    byte[] ico = { 0, 0, 1, 0, 1, 0, 16, 16 };
    assertTrue( BrandImages.accept( "client/spoon.ico", ico ).ok() );
    assertEquals( "IMAGE_TYPE", rule( "client/spoon.ico", png( 16, 16 ) ) );
  }

  @Test
  public void storedFilesAreCheckedWithoutDecoding() throws Exception {
    assertTrue( BrandImages.checkStored( "logos/mark.png", png( 32, 32 ) ).isEmpty() );
    assertEquals( "IMAGE_TYPE", BrandImages.checkStored( "logos/mark.png", "<svg/>".getBytes( StandardCharsets.UTF_8 ) ).get( 0 ).rule() );
    assertEquals( "IMAGE_PIXELS", BrandImages.checkStored( "logos/mark.png", png( 3000, 1 ) ).get( 0 ).rule() );
    assertEquals( "FONT_INVALID", BrandImages.checkStored( "fonts/a.woff2", new byte[] { 'w', 'O', 'F', '2' } ).get( 0 ).rule() );
  }
}
