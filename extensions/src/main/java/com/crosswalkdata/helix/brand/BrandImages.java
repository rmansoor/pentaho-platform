/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Image rules (CWBA-1481): PNG or JPEG by their bytes (whatever the name says), at most 512 KB and 2048 x 2048 pixels
 * (read from the header before anything is decoded, so a small file can't unpack into a huge image), decoded on the
 * server and written again as PNG, which drops metadata and anything hidden after the image data. SVG logos
 * (CWBA-1494, logos/*.svg only) go through {@link BrandSvg}: an allow-list rewrite.
 */
public final class BrandImages {

  public static final int MAX_BYTES = 512 * 1024;
  public static final int MAX_SIDE = 2048;
  /** client/*.ico (PDI client kit, phase 4): checked by its bytes and size only, not re-encoded. */
  public static final int MAX_ICO_BYTES = 512 * 1024;

  /** The stored bytes (PNG) or the problems. */
  public record Result( byte[] bytes, List<BrandProblem> problems ) {
    public boolean ok() {
      return problems.isEmpty();
    }
  }

  private BrandImages() {
  }

  /** SVG only for logos/ (the sign-in panel and client files stay raster). */
  static boolean svgAllowed( String path ) {
    return path.startsWith( "logos/" ) && path.endsWith( ".svg" );
  }

  /** Checks and re-encodes one uploaded or imported file of the pack. */
  public static Result accept( String path, byte[] bytes ) {
    List<BrandProblem> problems = new ArrayList<>();
    if ( path.startsWith( "fonts/" ) ) {
      problems.add( BrandProblem.of( path, "FONT_NOT_SUPPORTED", "Uploaded fonts are not supported yet; choose a font "
        + "from the list" ) );
      return new Result( null, problems );
    }
    if ( path.endsWith( ".ico" ) ) {
      if ( bytes.length > MAX_ICO_BYTES ) {
        problems.add( BrandProblem.of( path, "IMAGE_SIZE", path + " is larger than 512 KB" ) );
      } else if ( !"ico".equals( BrandPack.type( bytes ) ) ) {
        problems.add( BrandProblem.of( path, "IMAGE_TYPE", path + " is not an .ico file" ) );
      }
      return new Result( problems.isEmpty() ? bytes.clone() : null, problems );
    }
    if ( path.endsWith( ".svg" ) ) {
      BrandSvg.Result r = svgAllowed( path ) ? BrandSvg.sanitize( path, bytes ) : null;
      if ( r == null ) {
        problems.add( BrandProblem.of( path, "IMAGE_TYPE", path + ": SVG is allowed for logos only (logos/)" ) );
        return new Result( null, problems );
      }
      return new Result( r.bytes(), r.problems() );
    }
    if ( bytes.length > MAX_BYTES ) {
      problems.add( BrandProblem.of( path, "IMAGE_SIZE", path + " is larger than 512 KB" ) );
      return new Result( null, problems );
    }
    String type = BrandPack.type( bytes );
    if ( !"png".equals( type ) && !"jpg".equals( type ) ) {
      problems.add( BrandProblem.of( path, "IMAGE_TYPE", path + " is not a PNG or JPEG image" ) );
      return new Result( null, problems );
    }
    try ( ImageInputStream in = ImageIO.createImageInputStream( new ByteArrayInputStream( bytes ) ) ) {
      Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName( "png".equals( type ) ? "png" : "jpeg" );
      if ( in == null || !readers.hasNext() ) {
        problems.add( BrandProblem.of( path, "IMAGE_DECODE", path + " can't be read as an image" ) );
        return new Result( null, problems );
      }
      ImageReader reader = readers.next();
      try {
        reader.setInput( in, true, true );
        int w = reader.getWidth( 0 );
        int h = reader.getHeight( 0 );
        if ( w < 1 || h < 1 || w > MAX_SIDE || h > MAX_SIDE ) {
          problems.add( BrandProblem.of( path, "IMAGE_PIXELS", path + " is " + w + " x " + h + " pixels; at most "
            + MAX_SIDE + " x " + MAX_SIDE + " is allowed" ) );
          return new Result( null, problems );
        }
        BufferedImage image = reader.read( 0 );
        BufferedImage clean = new BufferedImage( w, h, image.getColorModel().hasAlpha()
          ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB );
        clean.createGraphics().drawImage( image, 0, 0, null );
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if ( !ImageIO.write( clean, "png", out ) ) {
          throw new IOException( "no PNG writer" );
        }
        return new Result( out.toByteArray(), problems );
      } finally {
        reader.dispose();
      }
    } catch ( IOException | RuntimeException e ) {
      problems.add( BrandProblem.of( path, "IMAGE_DECODE", path + " can't be read as an image" ) );
      return new Result( null, problems );
    }
  }

  /**
   * Checks a file already in a pack (stored files were re-encoded on the way in): type by bytes, size and pixels, no
   * decoding. For the validation of drafts and published packs.
   */
  public static List<BrandProblem> checkStored( String path, byte[] bytes ) {
    List<BrandProblem> problems = new ArrayList<>();
    if ( path.startsWith( "fonts/" ) ) {
      problems.add( BrandProblem.of( path, "FONT_NOT_SUPPORTED", "Uploaded fonts are not supported yet; choose a font "
        + "from the list" ) );
      return problems;
    }
    if ( path.endsWith( ".ico" ) ) {
      if ( bytes.length > MAX_ICO_BYTES || !"ico".equals( BrandPack.type( bytes ) ) ) {
        problems.add( BrandProblem.of( path, "IMAGE_TYPE", path + " is not an .ico file of at most 512 KB" ) );
      }
      return problems;
    }
    if ( path.endsWith( ".svg" ) ) {
      if ( !svgAllowed( path ) ) {
        problems.add( BrandProblem.of( path, "IMAGE_TYPE", path + ": SVG is allowed for logos only (logos/)" ) );
        return problems;
      }
      return new ArrayList<>( BrandSvg.checkStored( path, bytes ) );
    }
    if ( bytes.length > MAX_BYTES ) {
      problems.add( BrandProblem.of( path, "IMAGE_SIZE", path + " is larger than 512 KB" ) );
      return problems;
    }
    String type = BrandPack.type( bytes );
    if ( !"png".equals( type ) && !"jpg".equals( type ) ) {
      problems.add( BrandProblem.of( path, "IMAGE_TYPE", path + " is not a PNG or JPEG image" ) );
      return problems;
    }
    try ( ImageInputStream in = ImageIO.createImageInputStream( new ByteArrayInputStream( bytes ) ) ) {
      Iterator<ImageReader> readers = ImageIO.getImageReaders( in );
      if ( !readers.hasNext() ) {
        problems.add( BrandProblem.of( path, "IMAGE_DECODE", path + " can't be read as an image" ) );
        return problems;
      }
      ImageReader reader = readers.next();
      try {
        reader.setInput( in, true, true );
        int w = reader.getWidth( 0 );
        int h = reader.getHeight( 0 );
        if ( w < 1 || h < 1 || w > MAX_SIDE || h > MAX_SIDE ) {
          problems.add( BrandProblem.of( path, "IMAGE_PIXELS", path + " is " + w + " x " + h + " pixels; at most "
            + MAX_SIDE + " x " + MAX_SIDE + " is allowed" ) );
        }
      } finally {
        reader.dispose();
      }
    } catch ( IOException | RuntimeException e ) {
      problems.add( BrandProblem.of( path, "IMAGE_DECODE", path + " can't be read as an image" ) );
    }
    return problems;
  }
}
