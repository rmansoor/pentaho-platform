/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * A brand pack in memory (CWBA-1480): brand.json and its files by pack path (logos/mark.png). Immutable.
 */
public final class BrandPack {

  /** A pack path: one of the pack's folders, a plain lower-case name, a known extension. Nothing else is read. */
  public static final Pattern PATH =
    Pattern.compile( "^(?:(logos|signin|fonts|client)/[a-z0-9][a-z0-9-]{0,63}\\.(png|jpg|jpeg|woff2|ico)"
      + "|logos/[a-z0-9][a-z0-9-]{0,63}\\.svg)$" );

  static final ObjectMapper JSON = new ObjectMapper();

  private final ObjectNode brand;
  private final SortedMap<String, byte[]> files;

  public BrandPack( JsonNode brand, Map<String, byte[]> files ) {
    if ( brand == null || !brand.isObject() ) {
      throw new IllegalArgumentException( "brand.json must be an object" );
    }
    this.brand = ( (ObjectNode) brand ).deepCopy();
    TreeMap<String, byte[]> copy = new TreeMap<>();
    for ( Map.Entry<String, byte[]> e : files.entrySet() ) {
      if ( !PATH.matcher( e.getKey() ).matches() ) {
        throw new IllegalArgumentException( "Not a pack path: " + e.getKey() );
      }
      copy.put( e.getKey(), e.getValue().clone() );
    }
    this.files = Collections.unmodifiableSortedMap( copy );
  }

  /** The Helix default: schema number only, no files. */
  public static BrandPack helixDefault() {
    return new BrandPack( JSON.createObjectNode().put( "schema", BrandSchema.VERSION ), Map.of() );
  }

  /** A copy of brand.json. */
  public ObjectNode brand() {
    return brand.deepCopy();
  }

  public SortedMap<String, byte[]> files() {
    return files;
  }

  public byte[] file( String path ) {
    byte[] b = files.get( path );
    return b == null ? null : b.clone();
  }

  /** The same files with another brand.json. */
  public BrandPack withBrand( JsonNode newBrand ) {
    return new BrandPack( newBrand, files );
  }

  public BrandPack withFile( String path, byte[] bytes ) {
    TreeMap<String, byte[]> f = new TreeMap<>( files );
    if ( bytes == null ) {
      f.remove( path );
    } else {
      f.put( path, bytes );
    }
    return new BrandPack( brand, f );
  }

  /** True when brand.json says nothing but its schema, id or revision, and there are no files: the Helix look. */
  public boolean isDefault() {
    List<String> names = new ArrayList<>();
    brand.fieldNames().forEachRemaining( names::add );
    names.removeAll( List.of( "schema", "id", "revision" ) );
    return names.isEmpty() && files.isEmpty();
  }

  /** The pack paths brand.json names, in the order they appear. */
  public List<String> namedFiles() {
    List<String> out = new ArrayList<>();
    brand.path( "logos" ).forEach( n -> out.add( n.asText() ) );
    if ( brand.path( "signin" ).path( "panel" ).isTextual() ) {
      out.add( brand.path( "signin" ).path( "panel" ).asText() );
    }
    brand.path( "fonts" ).path( "sans" ).path( "files" ).forEach( n -> out.add( n.asText() ) );
    brand.path( "client" ).forEach( n -> out.add( n.asText() ) );
    return out;
  }

  /** 16 hex characters over the revision, brand.json and every file: the ETag of everything served from it. */
  public String hash( int revision ) {
    try {
      MessageDigest md = MessageDigest.getInstance( "SHA-256" );
      md.update( ( "helix-brand r" + revision + "\n" ).getBytes( StandardCharsets.UTF_8 ) );
      md.update( JSON.writeValueAsBytes( brand ) );
      for ( Map.Entry<String, byte[]> e : files.entrySet() ) {
        md.update( ( "\n" + e.getKey() + "\n" + e.getValue().length + "\n" ).getBytes( StandardCharsets.UTF_8 ) );
        md.update( e.getValue() );
      }
      return HexFormat.of().formatHex( md.digest() ).substring( 0, 16 );
    } catch ( NoSuchAlgorithmException | com.fasterxml.jackson.core.JsonProcessingException e ) {
      throw new IllegalStateException( e );
    }
  }

  /**
   * The served name of a file: the first 32 hex characters of its SHA-256 and its type by its bytes (images are stored
   * re-encoded as PNG, whatever their pack path's extension).
   */
  public static String assetName( byte[] bytes ) {
    try {
      String sha = HexFormat.of().formatHex( MessageDigest.getInstance( "SHA-256" ).digest( bytes ) ).substring( 0, 32 );
      return sha + "." + type( bytes );
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }

  /** png, jpg, woff2, ico, svg (an XML document, checked by BrandSvg) or bin, by the file's first bytes. */
  public static String type( byte[] b ) {
    if ( b.length >= 8 && ( b[ 0 ] & 0xff ) == 0x89 && b[ 1 ] == 'P' && b[ 2 ] == 'N' && b[ 3 ] == 'G' && b[ 4 ] == 0x0d
      && b[ 5 ] == 0x0a && b[ 6 ] == 0x1a && b[ 7 ] == 0x0a ) {
      return "png";
    }
    if ( b.length >= 3 && ( b[ 0 ] & 0xff ) == 0xff && ( b[ 1 ] & 0xff ) == 0xd8 && ( b[ 2 ] & 0xff ) == 0xff ) {
      return "jpg";
    }
    if ( b.length >= 4 && b[ 0 ] == 'w' && b[ 1 ] == 'O' && b[ 2 ] == 'F' && b[ 3 ] == '2' ) {
      return "woff2";
    }
    if ( b.length >= 4 && b[ 0 ] == 0 && b[ 1 ] == 0 && b[ 2 ] == 1 && b[ 3 ] == 0 ) {
      return "ico";
    }
    if ( BrandSvg.looksLikeSvg( b ) ) {
      return "svg";
    }
    return "bin";
  }
}
