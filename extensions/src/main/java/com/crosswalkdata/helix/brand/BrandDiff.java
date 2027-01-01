/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** What differs between two packs, field by field and file by file (the import preview, CWBA-1481). */
public final class BrandDiff {

  private BrandDiff() {
  }

  public static List<Map<String, Object>> changes( BrandPack from, BrandPack to ) {
    Map<String, JsonNode> a = new LinkedHashMap<>();
    Map<String, JsonNode> b = new LinkedHashMap<>();
    flatten( from.brand(), "", a );
    flatten( to.brand(), "", b );
    a.remove( "revision" );
    b.remove( "revision" );
    List<Map<String, Object>> out = new ArrayList<>();
    TreeSet<String> keys = new TreeSet<>( a.keySet() );
    keys.addAll( b.keySet() );
    for ( String k : keys ) {
      JsonNode x = a.get( k );
      JsonNode y = b.get( k );
      if ( x == null || y == null || !x.equals( y ) ) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put( "field", k );
        c.put( "from", x );
        c.put( "to", y );
        out.add( c );
      }
    }
    TreeSet<String> files = new TreeSet<>( from.files().keySet() );
    files.addAll( to.files().keySet() );
    for ( String f : files ) {
      byte[] x = from.files().get( f );
      byte[] y = to.files().get( f );
      if ( x == null || y == null || !Arrays.equals( x, y ) ) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put( "field", "files." + f );
        c.put( "from", x == null ? null : "present" );
        c.put( "to", y == null ? null : x == null ? "added" : "changed" );
        out.add( c );
      }
    }
    return out;
  }

  private static void flatten( JsonNode n, String path, Map<String, JsonNode> out ) {
    if ( n.isObject() ) {
      Iterator<Map.Entry<String, JsonNode>> it = n.fields();
      while ( it.hasNext() ) {
        Map.Entry<String, JsonNode> e = it.next();
        flatten( e.getValue(), path.isEmpty() ? e.getKey() : path + "." + e.getKey(), out );
      }
    } else {
      out.put( path, n );
    }
  }
}
