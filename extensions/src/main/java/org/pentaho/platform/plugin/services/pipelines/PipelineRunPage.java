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

package org.pentaho.platform.plugin.services.pipelines;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Where a link that used to run a transformation or job by being opened leads now (CWDI-326): to the console's page for
 * the file, which shows the file and the link's parameters and asks before it runs anything. Only while runs go to
 * workers; otherwise such a link works as before.
 */
public final class PipelineRunPage {
  /** What the PDI plugin's page answers to, by file; both run it. */
  private static final Set<String> RUNS = Set.of( "viewer", "generatedcontent" );
  /** The platform's own request parameters, and sign-in data that must not go into another address. */
  private static final Set<String> NOT_PARAMETERS = Set.of( "ts", "userid", "password", "j_username", "j_password", "_trust_user_",
    "_trust_locale_override_", "ticket", "locale", "layout" );

  private PipelineRunPage() {
  }

  /** Whether opening {@code generator} of this file runs it. */
  public static boolean runs( String fileName, String generator ) {
    String name = fileName == null ? "" : fileName.toLowerCase( Locale.ROOT );
    return generator != null && ( name.endsWith( ".ktr" ) || name.endsWith( ".kjb" ) ) && RUNS.contains( generator.toLowerCase( Locale.ROOT ) );
  }

  /**
   * @param contextPath the webapp's, such as {@code /pentaho}
   * @param parameters  the link's query parameters; the last value of each counts
   */
  public static URI of( String contextPath, String filePath, Map<String, String[]> parameters ) {
    ObjectNode values = new ObjectMapper().createObjectNode();
    parameters.forEach( ( name, all ) -> {
      if ( !NOT_PARAMETERS.contains( name.toLowerCase( Locale.ROOT ) ) && all != null && all.length > 0 && all[ all.length - 1 ] != null ) {
        values.putArray( name ).add( all[ all.length - 1 ] );
      }
    } );
    return URI.create( ( contextPath == null ? "" : contextPath ) + "/console/view?path=" + encode( filePath )
      + ( values.isEmpty() ? "" : "&values=" + encode( values.toString() ) ) );
  }

  private static String encode( String text ) {
    return URLEncoder.encode( text, StandardCharsets.UTF_8 ).replace( "+", "%20" );
  }
}
