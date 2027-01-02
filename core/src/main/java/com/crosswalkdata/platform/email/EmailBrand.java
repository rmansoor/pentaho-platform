/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.email;

import java.util.Iterator;
import java.util.ServiceLoader;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

/**
 * The brand in the server's e-mails (CWBA-1486): the default sender name and a short footer line. The brand lives in
 * the extensions module (com.crosswalkdata.helix.brand.BrandEmail), which this module can't see, so it is found with
 * {@link ServiceLoader}. Without a brand, or when it can't be read, e-mails are as before: sender "Helix", no footer.
 * Plain text only; the HTML layout with the e-mail logo comes later.
 */
public final class EmailBrand {

  private static final Log log = LogFactory.getLog( EmailBrand.class );

  /** The product's name in e-mail bundles ("emailFromName", the subscription text). */
  public static final String PRODUCT = "{product}";
  public static final String HELIX = "Helix";
  /** The usual plain-text signature separator ("-- "), then the footer line. */
  public static final String SEPARATOR = "\n\n-- \n";

  /** What the brand gives; every method may return null (then Helix's own is used). */
  public interface Provider {
    /** The product's name (the brand's name), or null for Helix. */
    String productName();

    /** The sender name for e-mails when Administration › Mail sets none, or null for the product name. */
    String senderName();

    /** One footer line under the e-mail's text, or null for none. */
    String footer();
  }

  private static volatile Provider provider;
  private static volatile boolean loaded;

  private EmailBrand() {
  }

  /** For tests, and for a server that registers the brand itself; null goes back to the {@link ServiceLoader} one. */
  public static void setProvider( Provider p ) {
    provider = p;
    loaded = p != null;
  }

  static Provider provider() {
    if ( !loaded ) {
      synchronized ( EmailBrand.class ) {
        if ( !loaded ) {
          try {
            Iterator<Provider> it = ServiceLoader.load( Provider.class, EmailBrand.class.getClassLoader() ).iterator();
            provider = it.hasNext() ? it.next() : null;
          } catch ( RuntimeException | LinkageError e ) {
            log.warn( "E-mails: the brand can't be loaded, so Helix's own sender name is used: " + e );
            provider = null;
          }
          loaded = true;
        }
      }
    }
    return provider;
  }

  /** The product's name: the brand's, else "Helix". */
  public static String productName() {
    String n = ask( 0 );
    return n != null ? n : HELIX;
  }

  /**
   * The sender name when Administration › Mail sets none: the brand's sender name, else the bundle text with
   * {product} replaced (the bundles say "{product}", so: the brand's name, else "Helix").
   */
  public static String senderName( String bundleText ) {
    String s = ask( 1 );
    if ( s != null ) {
      return s;
    }
    boolean usable = bundleText != null && !bundleText.isBlank() && !bundleText.startsWith( "!" );
    return usable ? product( bundleText ) : productName();
  }

  /** The sender name to use: the configured one when set, else {@link #senderName(String)}. */
  public static String senderName( String configured, String bundleText ) {
    return configured != null && !configured.isBlank() ? configured : senderName( bundleText );
  }

  /** The footer line, or null. */
  public static String footer() {
    return ask( 2 );
  }

  /** A text with {product} replaced by the product's name. */
  public static String product( String text ) {
    return text == null ? null : text.replace( PRODUCT, productName() );
  }

  /** A plain-text body with the footer line under it; the body itself when there is no footer or no body (null). */
  public static String withFooter( String body ) {
    String f = body == null ? null : footer();
    if ( f == null ) {
      return body;
    }
    return body.isEmpty() ? f : body + SEPARATOR + f;
  }

  /** 0 = product name, 1 = sender name, 2 = footer; one line, no control characters, null when blank or failing. */
  private static String ask( int what ) {
    Provider p = provider();
    if ( p == null ) {
      return null;
    }
    try {
      String v = what == 0 ? p.productName() : what == 1 ? p.senderName() : p.footer();
      if ( v == null ) {
        return null;
      }
      // e-mail headers and a one-line footer: never line breaks or other control characters
      v = v.replaceAll( "\\p{Cntrl}", " " ).replaceAll( "\\s+", " " ).trim();
      return v.isEmpty() ? null : v;
    } catch ( RuntimeException | LinkageError e ) {
      log.warn( "E-mails: the brand can't be read, so Helix's own is used: " + e );
      return null;
    }
  }
}
