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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A guard (CWDI-327): the platform's own code may start a transformation or job only where
 * {@link ServerRunExceptions#IN_PLATFORM} says. Anything new has to hand its pipeline to the run service, or be listed
 * there with its reason.
 */
public class ServerRunExceptionsTest {

  private static final Pattern STARTS = Pattern.compile( "new\\s+(?:org\\.pentaho\\.di\\.(?:trans|job)\\.)?(?:Trans|Job)\\s*\\(" );

  @Test
  public void onlyTheListedClassesStartATransformationOrJob() throws IOException {
    Path root = Path.of( "" ).toAbsolutePath();
    // run from the extensions module; the other modules are its siblings
    Path platform = root.getFileName().toString().equals( "extensions" ) ? root.getParent() : root;
    Set<String> found = new TreeSet<>();
    for ( String module : List.of( "api", "core", "repository", "scheduler", "extensions" ) ) {
      Path sources = platform.resolve( module ).resolve( "src/main/java" );
      if ( !Files.isDirectory( sources ) ) {
        continue;
      }
      try ( Stream<Path> files = Files.walk( sources ) ) {
        for ( Path file : (Iterable<Path>) files.filter( f -> f.toString().endsWith( ".java" ) )::iterator ) {
          if ( STARTS.matcher( Files.readString( file, StandardCharsets.UTF_8 ) ).find() ) {
            String name = sources.relativize( file ).toString().replace( '/', '.' ).replace( '\\', '.' );
            found.add( name.substring( 0, name.length() - ".java".length() ) );
          }
        }
      }
    }
    assertTrue( "the sources were found", found.contains( "org.pentaho.platform.plugin.action.kettle.KettleComponent" ) );
    assertEquals( "Start no transformation or job in the server outside ServerRunExceptions.IN_PLATFORM; hand it to the "
      + "run service, or list it there with its reason", new TreeSet<>( ServerRunExceptions.IN_PLATFORM.keySet() ), found );
  }

  @Test
  public void everyExceptionSaysWhy() {
    ServerRunExceptions.IN_PLATFORM.forEach( ( name, why ) -> assertTrue( name, why.length() > 20 ) );
    ServerRunExceptions.ELSEWHERE.forEach( ( name, why ) -> assertTrue( name, why.length() > 20 ) );
  }
}
