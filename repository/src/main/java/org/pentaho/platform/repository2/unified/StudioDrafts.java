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
package org.pentaho.platform.repository2.unified;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Pattern;

/**
 * CWBA-832: a Report Designer draft is a new report its author hasn't saved yet. It lives in the author's hidden
 * drafts folder, {@code /home/<user>/.drafts/<uuid>.prpt}. Nothing may schedule, share or publish one: the author
 * saves it in a folder first.
 */
public final class StudioDrafts {

  /** What the refusal says. */
  public static final String REFUSED = "This is an unsaved report. Save it in a folder first.";

  /** A draft's name: a lower-case UUID, then ".prpt". */
  private static final Pattern NAME =
    Pattern.compile( "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.prpt" );

  private StudioDrafts() {
  }

  /**
   * Whether {@code path} is exactly a draft, {@code /home/<user>/.drafts/<uuid>.prpt}, once "//", "." and ".." are
   * resolved as the repository would. A repository path id (":home:user:.drafts:…") counts too.
   */
  public static boolean isStudioDraft( String path ) {
    if ( path == null || path.isEmpty() ) {
      return false;
    }
    String p = path.indexOf( '/' ) < 0 ? path.replace( ':', '/' ) : path;
    Deque<String> parts = new ArrayDeque<>();
    for ( String s : p.split( "/" ) ) {
      if ( s.isEmpty() || s.equals( "." ) ) {
        continue;
      }
      if ( s.equals( ".." ) ) {
        parts.pollLast();
        continue;
      }
      parts.addLast( s );
    }
    if ( parts.size() != 4 ) {
      return false;
    }
    String[] s = parts.toArray( new String[ 0 ] );
    return s[ 0 ].equals( "home" ) && !s[ 1 ].isBlank() && s[ 2 ].equals( ".drafts" ) && NAME.matcher( s[ 3 ] ).matches();
  }

  /** Refuses a draft, with a message the user can act on. */
  public static void refuseDraft( String path ) {
    if ( isStudioDraft( path ) ) {
      throw new DataSourceFileRefusedException( REFUSED );
    }
  }
}
