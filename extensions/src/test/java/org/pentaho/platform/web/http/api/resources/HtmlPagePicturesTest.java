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

package org.pentaho.platform.web.http.api.resources;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** CWBA-541: only this run's own pictures go into the page, and only PNG, JPEG and GIF. */
public class HtmlPagePicturesTest {
  static final String TOKEN = "0123456789abcdef0123456789abcdef";
  static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3 };
  static final byte[] GIF = { 'G', 'I', 'F', '8', '9', 'a', 0, 0 };
  static final byte[] JPEG = { (byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0, 9 };

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();
  private File folder;
  private final long start = System.currentTimeMillis() - 1_000;

  @Before
  public void setUp() throws Exception {
    folder = tmp.newFolder( "system-tmp" );
  }

  private File picture( String name, byte[] data ) throws IOException {
    File f = new File( folder, name );
    Files.write( f.toPath(), data );
    return f;
  }

  private static String link( String name ) {
    return "/pentaho/helix-embed/" + TOKEN + "/" + name;
  }

  private HtmlPagePictures pictures( long max ) {
    return new HtmlPagePictures( TOKEN, folder, start, max );
  }

  @Test
  public void thisRunsPicturesArePutIntoThePage() throws Exception {
    picture( "logo123.png", PNG );
    picture( "chart456.gif", GIF );
    picture( "photo.jpeg", JPEG );
    String page = "<img src=\"" + link( "logo123.png" ) + "\"><div style=\"background:url(" + link( "chart456.gif" )
      + ")\"></div><img src='" + link( "photo.jpeg" ) + "'><img src=\"" + link( "logo123.png" ) + "\">Ünïcode";
    String out = new String( pictures( 1 << 20 ).embed( page.getBytes( StandardCharsets.UTF_8 ) ), StandardCharsets.UTF_8 );
    String png = "data:image/png;base64," + Base64.getEncoder().encodeToString( PNG );
    assertEquals( "<img src=\"" + png + "\"><div style=\"background:url(data:image/gif;base64,"
      + Base64.getEncoder().encodeToString( GIF ) + ")\"></div><img src='data:image/jpeg;base64,"
      + Base64.getEncoder().encodeToString( JPEG ) + "'><img src=\"" + png + "\">Ünïcode", out );
    assertEquals( 3, pictures( 1 << 20 ).picturesOf( page.getBytes( StandardCharsets.UTF_8 ) ).size() );
  }

  @Test
  public void linksThatArentThisRunsAreLeftAlone() throws Exception {
    picture( "logo.png", PNG );
    String page = "<img src=\"/pentaho/helix-embed/ffffffffffffffffffffffffffffffff/logo.png\">"
      + "<img src=\"https://example.com/x.png\"><img src=\"file:///etc/passwd\"><img src=\"/pentaho/helix-embed/" + TOKEN + "/../x.png\">";
    byte[] bytes = page.getBytes( StandardCharsets.UTF_8 );
    // another token, a URL, a local file and a path out of the folder are not this run's pictures: left as they are
    assertEquals( page, new String( pictures( 1 << 20 ).embed( bytes ), StandardCharsets.UTF_8 ) );
    assertTrue( pictures( 1 << 20 ).picturesOf( bytes ).isEmpty() );
  }

  @Test
  public void onlyFilesDirectlyInTheFolderAndWrittenDuringTheRun() throws Exception {
    File outside = tmp.newFile( "secret.png" );
    Files.write( outside.toPath(), PNG );
    File old = picture( "old.png", PNG );
    assertTrue( old.setLastModified( start - 60_000 ) );
    for ( String name : new String[] { "old.png", "secret.png" } ) {
      try {
        pictures( 1 << 20 ).embed( ( "<img src=\"" + link( name ) + "\">" ).getBytes( StandardCharsets.UTF_8 ) );
        fail( name );
      } catch ( IOException e ) {
        assertTrue( e.getMessage(), e.getMessage().contains( "isn't there any more" ) );
      }
    }
    File link = new File( folder, "linked.png" );
    Files.createSymbolicLink( link.toPath(), outside.toPath() );
    try {
      pictures( 1 << 20 ).embed( ( "<img src=\"" + link( "linked.png" ) + "\">" ).getBytes( StandardCharsets.UTF_8 ) );
      fail( "a link out of the folder" );
    } catch ( IOException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "isn't there any more" ) );
    }
    assertTrue( pictures( 1 << 20 ).picturesOf( ( "<img src=\"" + link( "linked.png" ) + "\">" ).getBytes( StandardCharsets.UTF_8 ) ).isEmpty() );
  }

  @Test
  public void onlyPngJpegAndGifByTheirFirstBytes() throws Exception {
    picture( "page.png", "<svg onload=alert(1)>".getBytes( StandardCharsets.UTF_8 ) );
    try {
      pictures( 1 << 20 ).embed( ( "<img src=\"" + link( "page.png" ) + "\">" ).getBytes( StandardCharsets.UTF_8 ) );
      fail();
    } catch ( IOException e ) {
      assertEquals( "A picture of the report isn't a PNG, JPEG or GIF, so it can't be put into the page; nothing was saved.", e.getMessage() );
    }
    assertFalse( HtmlPagePictures.typeOf( new byte[ 0 ] ) != null );
  }

  @Test
  public void aPageOverTheLimitFailsAndRepeatedPicturesCountEachTime() throws Exception {
    picture( "big.png", new byte[] { (byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 } );
    String once = "<img src=\"" + link( "big.png" ) + "\">";
    byte[] embeddedOnce = pictures( 1 << 20 ).embed( once.getBytes( StandardCharsets.UTF_8 ) );
    try {
      pictures( embeddedOnce.length + 10 ).embed( ( once + once ).getBytes( StandardCharsets.UTF_8 ) );
      fail();
    } catch ( IOException e ) {
      assertTrue( e.getMessage(), e.getMessage().startsWith( "The HTML page with its pictures would be" ) );
    }
  }

  @Test
  public void theTokenIsChecked() {
    try {
      new HtmlPagePictures( "../x", folder, 0, 1 );
      fail();
    } catch ( IllegalArgumentException expected ) {
      // fine
    }
    assertEquals( "helix-embed/" + TOKEN + "/{0}", HtmlPagePictures.pattern( TOKEN ) );
    List<File> none = pictures( 1 ).picturesOf( new byte[ 0 ] );
    assertTrue( none.isEmpty() );
  }
}
