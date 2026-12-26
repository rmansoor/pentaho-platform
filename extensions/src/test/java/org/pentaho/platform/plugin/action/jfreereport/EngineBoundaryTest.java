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



package org.pentaho.platform.plugin.action.jfreereport;

import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.pentaho.platform.plugin.services.importer.PRPTImportHandler;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Code outside the Reporting engine's own server classes names no engine class (CWBA-876): it calls
 * {@code ReportingService}. The engine's own classes are in {@code org.pentaho.platform.plugin.action.jfreereport}; they
 * move with the engine into the Reporting runtime plugin (CWBA-877). The small shared libraries {@code libbase} and
 * {@code libloader} stay in the server and are allowed.
 *
 * <p>The check reads the class names in every compiled class of this module, so it also catches a name used only in a
 * method body.
 */
public class EngineBoundaryTest {

  private static final String ENGINE_OWN_PACKAGE = "org/pentaho/platform/plugin/action/jfreereport/";

  /** The engine, its engine-only libraries and its server glue. libbase and libloader are shared and not listed. */
  private static final Pattern ENGINE = Pattern.compile( "org/pentaho/reporting/(engine|platform)/"
    + "|org/pentaho/reporting/libraries/(docbundle|repository|formula|fonts|css|xmlns|serializer|pixie|designtime|"
    + "libsparklines|formatting)/|org/pentaho/plugin/jfreereport/|org/pentaho/jfreereport/" );

  @Test
  public void noClassOutsideTheEnginesOwnPackageNamesAnEngineClass() throws IOException {
    Path classes = new File( PRPTImportHandler.class.getProtectionDomain().getCodeSource().getLocation().getPath() ).toPath();
    List<String> found = new ArrayList<>();
    try ( Stream<Path> files = Files.walk( classes ) ) {
      for ( Path file : (Iterable<Path>) files.filter( f -> f.toString().endsWith( ".class" ) )::iterator ) {
        String name = classes.relativize( file ).toString().replace( File.separatorChar, '/' );
        if ( name.startsWith( ENGINE_OWN_PACKAGE ) ) {
          continue;
        }
        Matcher m = ENGINE.matcher( new String( Files.readAllBytes( file ), StandardCharsets.ISO_8859_1 ) );
        if ( m.find() ) {
          found.add( name + " names " + m.group() );
        }
      }
    }
    assertTrue( "These classes name an engine class; call ReportingService instead: " + found, found.isEmpty() );
  }
}
