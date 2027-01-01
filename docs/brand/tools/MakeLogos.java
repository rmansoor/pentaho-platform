/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Makes the sample brand packs' logos (CWBA-1479). Run: java MakeLogos.java <samples dir> */
public class MakeLogos {
  static void mark( File f, int s, Color bg, Color fg, String letter ) throws Exception {
    BufferedImage im = new BufferedImage( s, s, BufferedImage.TYPE_INT_ARGB );
    Graphics2D g = im.createGraphics();
    g.setRenderingHint( RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON );
    g.setRenderingHint( RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON );
    g.setColor( bg );
    g.fillRoundRect( 0, 0, s, s, s / 4, s / 4 );
    g.setColor( fg );
    g.setFont( new Font( Font.SANS_SERIF, Font.BOLD, (int) ( s * 0.62 ) ) );
    FontMetrics m = g.getFontMetrics();
    g.drawString( letter, ( s - m.stringWidth( letter ) ) / 2, ( s - m.getHeight() ) / 2 + m.getAscent() );
    g.dispose();
    ImageIO.write( im, "png", f );
  }

  static void word( File f, int w, int h, Color mark, Color ink, String letter, String text, String fmt, Color bg )
    throws Exception {
    BufferedImage im = new BufferedImage( w, h, bg == null ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB );
    Graphics2D g = im.createGraphics();
    g.setRenderingHint( RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON );
    g.setRenderingHint( RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON );
    if ( bg != null ) {
      g.setColor( bg );
      g.fillRect( 0, 0, w, h );
    }
    int s = (int) ( h * 0.7 ), y0 = ( h - s ) / 2;
    g.setColor( mark );
    g.fillRoundRect( y0, y0, s, s, s / 4, s / 4 );
    g.setColor( Color.WHITE );
    g.setFont( new Font( Font.SANS_SERIF, Font.BOLD, (int) ( s * 0.62 ) ) );
    FontMetrics m = g.getFontMetrics();
    g.drawString( letter, y0 + ( s - m.stringWidth( letter ) ) / 2, y0 + ( s - m.getHeight() ) / 2 + m.getAscent() );
    g.setColor( ink );
    // the largest size up to 42 % of the height at which the whole name fits, with a margin on the right
    int x = y0 * 2 + s, room = w - x - y0;
    int size = (int) ( h * 0.42 );
    do {
      g.setFont( new Font( Font.SANS_SERIF, Font.BOLD, size ) );
      m = g.getFontMetrics();
    } while ( m.stringWidth( text ) > room && --size > 8 );
    g.drawString( text, x, ( h - m.getHeight() ) / 2 + m.getAscent() );
    g.dispose();
    ImageIO.write( im, fmt, f );
  }

  public static void main( String[] a ) throws Exception {
    File acme = new File( a[ 0 ], "acme-analytics" ), nw = new File( a[ 0 ], "lakeside-health" );
    new File( acme, "logos" ).mkdirs();
    new File( acme, "signin" ).mkdirs();
    new File( nw, "logos" ).mkdirs();
    Color green = new Color( 0x0b6e4f ), night = new Color( 0x14201c ), light = new Color( 0xe4efe9 );
    mark( new File( acme, "logos/mark.png" ), 256, green, Color.WHITE, "A" );
    mark( new File( acme, "logos/favicon.png" ), 32, green, Color.WHITE, "A" );
    mark( new File( acme, "logos/apple-touch.png" ), 180, green, Color.WHITE, "A" );
    word( new File( acme, "logos/wordmark-light.png" ), 640, 160, green, night, "A", "Acme Analytics", "png", null );
    word( new File( acme, "logos/wordmark-dark.png" ), 640, 160, new Color( 0x4fc79b ), light, "A", "Acme Analytics", "png", null );
    word( new File( acme, "logos/email.png" ), 400, 100, green, night, "A", "Acme Analytics", "png", null );
    word( new File( acme, "logos/pdf.jpg" ), 600, 150, green, night, "A", "Acme Analytics", "jpg", Color.WHITE );
    BufferedImage panel = new BufferedImage( 800, 1000, BufferedImage.TYPE_INT_RGB );
    Graphics2D g = panel.createGraphics();
    g.setPaint( new GradientPaint( 0, 0, new Color( 0x0d2b24 ), 800, 1000, green ) );
    g.fillRect( 0, 0, 800, 1000 );
    g.dispose();
    ImageIO.write( panel, "jpg", new File( acme, "signin/panel.jpg" ) );
    Color purple = new Color( 0x7a1fa2 );
    mark( new File( nw, "logos/mark.png" ), 256, purple, Color.WHITE, "L" );
    mark( new File( nw, "logos/favicon.png" ), 32, purple, Color.WHITE, "L" );
  }
}
