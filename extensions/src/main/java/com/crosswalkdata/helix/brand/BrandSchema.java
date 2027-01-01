/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Checks a brand.json against brand-pack-v1.schema.json (CWBA-1480). The schema file is the one source of truth; this
 * reads the small part of JSON Schema 2020-12 it uses (type, const, enum, pattern, lengths, minimum, properties,
 * required, additionalProperties, propertyNames, maxProperties, items, item counts, oneOf, local $ref). A schema that
 * uses any other keyword is refused when loaded, so the two can't drift apart unnoticed. The tests compare the answers
 * with a full validator.
 */
public final class BrandSchema {

  public static final String RESOURCE = "/com/crosswalkdata/helix/brand/brand-pack-v1.schema.json";
  /** The brand.json schema number this server writes; it reads this one and older ones. */
  public static final int VERSION = 1;

  static final Set<String> KNOWN = Set.of( "$schema", "$id", "$defs", "$ref", "title", "description", "type", "const",
    "enum", "pattern", "minLength", "maxLength", "minimum", "properties", "required", "additionalProperties",
    "propertyNames", "maxProperties", "items", "minItems", "maxItems", "oneOf" );

  private static final ObjectMapper JSON = new ObjectMapper();
  private static volatile BrandSchema instance;

  private final JsonNode root;
  private final Map<String, Pattern> patterns = new ConcurrentHashMap<>();

  BrandSchema( JsonNode root ) {
    this.root = root;
    check( root, "#" );
  }

  public static BrandSchema get() {
    BrandSchema s = instance;
    if ( s == null ) {
      try ( InputStream in = BrandSchema.class.getResourceAsStream( RESOURCE ) ) {
        if ( in == null ) {
          throw new IllegalStateException( "Missing " + RESOURCE );
        }
        s = new BrandSchema( JSON.readTree( in ) );
      } catch ( IOException e ) {
        throw new UncheckedIOException( e );
      }
      instance = s;
    }
    return s;
  }

  private static void check( JsonNode schema, String where ) {
    if ( !schema.isObject() ) {
      return;
    }
    Iterator<Map.Entry<String, JsonNode>> it = schema.fields();
    while ( it.hasNext() ) {
      Map.Entry<String, JsonNode> e = it.next();
      String k = e.getKey();
      if ( !KNOWN.contains( k ) ) {
        throw new IllegalStateException( "brand schema keyword not supported: " + k + " at " + where );
      }
      switch ( k ) {
        case "$defs":
        case "properties":
          e.getValue().fields().forEachRemaining( p -> check( p.getValue(), where + "/" + p.getKey() ) );
          break;
        case "additionalProperties":
        case "items":
        case "propertyNames":
          check( e.getValue(), where + "/" + k );
          break;
        case "oneOf":
          e.getValue().forEach( o -> check( o, where + "/oneOf" ) );
          break;
        default:
          break;
      }
    }
  }

  /** The problems of a brand.json (empty when it fits). Fields are dotted paths: colors.light.fg, colors.chart.2. */
  public List<BrandProblem> validate( JsonNode brand ) {
    List<BrandProblem> out = new ArrayList<>();
    validate( brand, root, "", out );
    return out;
  }

  private JsonNode resolve( JsonNode schema ) {
    JsonNode ref = schema.get( "$ref" );
    if ( ref == null ) {
      return schema;
    }
    String r = ref.asText();
    if ( !r.startsWith( "#/$defs/" ) ) {
      throw new IllegalStateException( "brand schema: only local $defs references are supported: " + r );
    }
    JsonNode target = root.path( "$defs" ).path( r.substring( 8 ) );
    if ( target.isMissingNode() ) {
      throw new IllegalStateException( "brand schema: unknown reference " + r );
    }
    return target;
  }

  private static String child( String path, String name ) {
    return path.isEmpty() ? name : path + "." + name;
  }

  private static String label( String path ) {
    return path.isEmpty() ? "brand.json" : path;
  }

  private void validate( JsonNode node, JsonNode schema, String path, List<BrandProblem> out ) {
    // $ref applies together with the keywords beside it (2020-12)
    if ( schema.has( "$ref" ) ) {
      validate( node, resolve( schema ), path, out );
    }
    JsonNode type = schema.get( "type" );
    if ( type != null && !hasType( node, type.asText() ) ) {
      out.add( BrandProblem.of( label( path ), "SCHEMA", label( path ) + " must be " + article( type.asText() ) ) );
      return;
    }
    if ( schema.has( "const" ) && !equal( schema.get( "const" ), node ) ) {
      out.add( BrandProblem.of( label( path ), "SCHEMA", label( path ) + " must be " + schema.get( "const" ) ) );
    }
    if ( schema.has( "enum" ) ) {
      boolean found = false;
      for ( JsonNode v : schema.get( "enum" ) ) {
        found |= equal( v, node );
      }
      if ( !found ) {
        out.add( BrandProblem.of( label( path ), "SCHEMA", label( path ) + " must be one of " + schema.get( "enum" ) ) );
      }
    }
    if ( node.isTextual() ) {
      String s = node.asText();
      int len = s.codePointCount( 0, s.length() );
      if ( schema.has( "minLength" ) && len < schema.get( "minLength" ).asInt() ) {
        out.add( BrandProblem.of( label( path ), "SCHEMA", label( path ) + " is empty or too short" ) );
      }
      if ( schema.has( "maxLength" ) && len > schema.get( "maxLength" ).asInt() ) {
        out.add( BrandProblem.of( label( path ), "SCHEMA",
          label( path ) + " is longer than " + schema.get( "maxLength" ).asInt() + " characters" ) );
      }
      if ( schema.has( "pattern" ) && !pattern( schema.get( "pattern" ).asText() ).matcher( s ).find() ) {
        out.add( BrandProblem.of( label( path ), "SCHEMA", label( path ) + " has a value that is not allowed" ) );
      }
    }
    if ( node.isNumber() && schema.has( "minimum" ) && node.asDouble() < schema.get( "minimum" ).asDouble() ) {
      out.add( BrandProblem.of( label( path ), "SCHEMA", label( path ) + " is below " + schema.get( "minimum" ) ) );
    }
    if ( node.isObject() ) {
      object( node, schema, path, out );
    }
    if ( node.isArray() ) {
      if ( schema.has( "minItems" ) && node.size() < schema.get( "minItems" ).asInt() ) {
        out.add( BrandProblem.of( label( path ), "SCHEMA", label( path ) + " has too few entries" ) );
      }
      if ( schema.has( "maxItems" ) && node.size() > schema.get( "maxItems" ).asInt() ) {
        out.add( BrandProblem.of( label( path ), "SCHEMA",
          label( path ) + " has more than " + schema.get( "maxItems" ).asInt() + " entries" ) );
      }
      if ( schema.has( "items" ) ) {
        for ( int i = 0; i < node.size(); i++ ) {
          validate( node.get( i ), schema.get( "items" ), child( path, String.valueOf( i ) ), out );
        }
      }
    }
    if ( schema.has( "oneOf" ) ) {
      int matches = 0;
      for ( JsonNode option : schema.get( "oneOf" ) ) {
        List<BrandProblem> probe = new ArrayList<>();
        validate( node, option, path, probe );
        if ( probe.isEmpty() ) {
          matches++;
        }
      }
      if ( matches != 1 ) {
        out.add( BrandProblem.of( label( path ), "SCHEMA", label( path ) + " has a value that is not allowed" ) );
      }
    }
  }

  private void object( JsonNode node, JsonNode schema, String path, List<BrandProblem> out ) {
    if ( schema.has( "maxProperties" ) && node.size() > schema.get( "maxProperties" ).asInt() ) {
      out.add( BrandProblem.of( label( path ), "SCHEMA", label( path ) + " has too many entries" ) );
    }
    if ( schema.has( "required" ) ) {
      for ( JsonNode r : schema.get( "required" ) ) {
        if ( !node.has( r.asText() ) ) {
          out.add( BrandProblem.of( child( path, r.asText() ), "SCHEMA", child( path, r.asText() ) + " is required" ) );
        }
      }
    }
    JsonNode props = schema.path( "properties" );
    JsonNode additional = schema.get( "additionalProperties" );
    JsonNode names = schema.get( "propertyNames" );
    Set<String> seen = new HashSet<>();
    Iterator<Map.Entry<String, JsonNode>> it = node.fields();
    while ( it.hasNext() ) {
      Map.Entry<String, JsonNode> e = it.next();
      String key = e.getKey();
      seen.add( key );
      String p = child( path, key );
      if ( names != null ) {
        List<BrandProblem> probe = new ArrayList<>();
        validate( JSON.getNodeFactory().textNode( key ), names, p, probe );
        if ( !probe.isEmpty() ) {
          out.add( BrandProblem.of( p, "SCHEMA", "\"" + key + "\" is not allowed as a name in " + label( path ) ) );
          continue;
        }
      }
      if ( props.has( key ) ) {
        validate( e.getValue(), props.get( key ), p, out );
      } else if ( additional != null && additional.isBoolean() && !additional.asBoolean() ) {
        out.add( BrandProblem.of( p, "SCHEMA", p + " is not a known field" ) );
      } else if ( additional != null && additional.isObject() ) {
        validate( e.getValue(), additional, p, out );
      }
    }
  }

  private Pattern pattern( String regex ) {
    return patterns.computeIfAbsent( regex, Pattern::compile );
  }

  private static boolean hasType( JsonNode node, String type ) {
    switch ( type ) {
      case "object":
        return node.isObject();
      case "array":
        return node.isArray();
      case "string":
        return node.isTextual();
      case "boolean":
        return node.isBoolean();
      case "integer":
        return node.isIntegralNumber() || ( node.isNumber() && node.asDouble() == Math.rint( node.asDouble() ) );
      case "number":
        return node.isNumber();
      default:
        throw new IllegalStateException( "brand schema: type not supported: " + type );
    }
  }

  private static boolean equal( JsonNode a, JsonNode b ) {
    if ( a.isNumber() && b.isNumber() ) {
      return a.asDouble() == b.asDouble();
    }
    return a.equals( b );
  }

  private static String article( String type ) {
    return ( "object".equals( type ) || "array".equals( type ) || "integer".equals( type ) ? "an " : "a " ) + type;
  }
}
