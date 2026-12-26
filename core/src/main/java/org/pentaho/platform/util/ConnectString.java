/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.util;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * An OLAP connect string such as {@code Provider=mondrian;DataSource=SampleData;Catalog='a;b'}, read and written the
 * way the Analysis engine reads and writes it (CWBA-892). Core code uses this instead of the engine's own parser, so it
 * works on a server without the Analysis plugin.
 *
 * <p>The rules:
 * <ul>
 *   <li>Settings are {@code name=value} separated by {@code ;}. A doubled {@code ==} in a name stands for one {@code =}.
 *   Spaces around a name are dropped; a name with nothing after it (trailing spaces after the last {@code ;}) ends the
 *   string.</li>
 *   <li>A value is trimmed. A value may be quoted with {@code '} or {@code "}; inside, that quote is doubled to stand for
 *   itself, and {@code ;} is part of the value. After the closing quote only spaces may come before the next
 *   {@code ;}.</li>
 *   <li>Names are compared without regard to case. A later setting replaces an earlier one with the same name, except
 *   {@code Provider}: the first one stays.</li>
 *   <li>{@link #toString()} writes {@code name=value} joined by {@code "; "}, quoting a value that holds a {@code ;} with
 *   {@code '} (doubling the {@code '} inside), and writing a null value as {@code 'null'}.</li>
 * </ul>
 * A string that breaks the rules (an unclosed quote, text after a closing quote) is refused with an
 * {@link IllegalArgumentException}.
 */
public final class ConnectString implements Iterable<Map.Entry<String, String>> {

  private static final String PROVIDER = "Provider";

  private final List<Map.Entry<String, String>> settings = new ArrayList<>();

  /** An empty connect string. */
  public ConnectString() {
  }

  /** Reads a connect string; null or empty gives an empty one. */
  public static ConnectString parse( String text ) {
    ConnectString result = new ConnectString();
    if ( text != null ) {
      new Reader( text ).readInto( result );
    }
    return result;
  }

  /** The value of a setting (the name in any case), or null when it isn't set. */
  public String get( String name ) {
    return get( name, null );
  }

  /** The value of a setting (the name in any case), or {@code fallback} when it isn't set. */
  public String get( String name, String fallback ) {
    for ( Map.Entry<String, String> s : settings ) {
      if ( s.getKey().equalsIgnoreCase( name ) ) {
        return s.getValue();
      }
    }
    return fallback;
  }

  /**
   * Sets a value, in place of an earlier one with the same name (any case), and answers the earlier value. A
   * {@code Provider} that is set already keeps its first value.
   */
  public String put( String name, String value ) {
    for ( int i = 0; i < settings.size(); i++ ) {
      Map.Entry<String, String> s = settings.get( i );
      if ( s.getKey().equalsIgnoreCase( name ) ) {
        if ( !PROVIDER.equalsIgnoreCase( name ) ) {
          settings.set( i, new AbstractMap.SimpleEntry<>( s.getKey(), value ) );
        }
        return s.getValue();
      }
    }
    settings.add( new AbstractMap.SimpleEntry<>( name, value ) );
    return null;
  }

  /** Removes every setting with this name (any case); answers whether there was one. */
  public boolean remove( String name ) {
    return settings.removeIf( s -> s.getKey().equalsIgnoreCase( name ) );
  }

  /** The settings in the order they were first set; each entry's key is the name as first written. */
  public List<Map.Entry<String, String>> settings() {
    return Collections.unmodifiableList( settings );
  }

  @Override
  public Iterator<Map.Entry<String, String>> iterator() {
    return settings().iterator();
  }

  @Override
  public String toString() {
    StringBuilder out = new StringBuilder();
    for ( Map.Entry<String, String> s : settings ) {
      if ( out.length() > 0 ) {
        out.append( "; " );
      }
      out.append( s.getKey() ).append( '=' );
      String value = s.getValue();
      if ( value == null ) {
        out.append( "'null'" );
      } else if ( value.indexOf( ';' ) < 0 ) {
        out.append( value );
      } else {
        // as the engine writes it: a value that starts or ends with ' already is not given another quote there
        if ( value.charAt( 0 ) != '\'' ) {
          out.append( '\'' );
        }
        out.append( value.replace( "'", "''" ) );
        if ( value.charAt( value.length() - 1 ) != '\'' ) {
          out.append( '\'' );
        }
      }
    }
    return out.toString();
  }

  /** Reads one connect string, left to right. */
  private static final class Reader {
    private final String text;
    private int at;

    Reader( String text ) {
      this.text = text;
    }

    private boolean atEnd() {
      return at >= text.length();
    }

    private char current() {
      return text.charAt( at );
    }

    void readInto( ConnectString result ) {
      while ( !atEnd() ) {
        String name = name();
        if ( name == null ) {
          return;
        }
        String value;
        if ( atEnd() ) {
          value = "";
        } else if ( current() == ';' ) {
          at++;
          value = "";
        } else {
          value = value();
        }
        result.put( name, value );
      }
    }

    /** The name up to its '=' (a doubled '==' stays in the name as one '='); null when only spaces are left. */
    private String name() {
      StringBuilder name = new StringBuilder();
      while ( true ) {
        char c = current();
        if ( c == '=' ) {
          at++;
          if ( !atEnd() && current() == '=' ) {
            name.append( '=' );
            at++;
            continue;
          }
          return name.toString().trim();
        }
        if ( c == ' ' && name.length() == 0 ) {
          at++;
          if ( atEnd() ) {
            return null;
          }
          continue;
        }
        name.append( c );
        at++;
        if ( atEnd() ) {
          return name.toString().trim();
        }
      }
    }

    /** The value up to its ';' or the end; a quoted value may hold ';'. */
    private String value() {
      while ( current() == ' ' ) {
        at++;
        if ( atEnd() ) {
          return "";
        }
      }
      char c = current();
      if ( c != '\'' && c != '"' ) {
        int semicolon = text.indexOf( ';', at );
        String value = semicolon < 0 ? text.substring( at ) : text.substring( at, semicolon );
        at = semicolon < 0 ? text.length() : semicolon + 1;
        return value.trim();
      }
      String value = quoted( c );
      while ( !atEnd() && current() == ' ' ) {
        at++;
      }
      if ( atEnd() ) {
        return value;
      }
      if ( current() == ';' ) {
        at++;
        return value;
      }
      throw new IllegalArgumentException( "quoted value ended too soon, at position " + at + " in '" + text + "'" );
    }

    /** A value in {@code quote}s, in which a doubled quote stands for one. */
    private String quoted( char quote ) {
      at++; // the opening quote
      StringBuilder value = new StringBuilder();
      while ( !atEnd() ) {
        char c = current();
        at++;
        if ( c != quote ) {
          value.append( c );
        } else if ( !atEnd() && current() == quote ) {
          value.append( quote );
          at++;
        } else {
          return value.toString();
        }
      }
      throw new IllegalArgumentException( "Connect string '" + text + "' contains unterminated quoted value '" + value
        + "'" );
    }
  }
}
