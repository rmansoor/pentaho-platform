/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.web;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * CWBA-933: the helix-10.1 server ships without the Reporting platform plugin (it comes back with CWBA-1536), so the
 * server's Spring configuration names none of its classes. A bean of a missing class would fail when asked for.
 */
public class ServerWithoutReportingConfigTest {

  private static final Path SYSTEM = Paths.get( "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system" );

  @Test
  public void noSpringFileOfTheServerNamesAReportingPluginClass() throws Exception {
    List<String> found;
    try ( Stream<Path> files = Files.list( SYSTEM ) ) {
      found = files.filter( f -> f.toString().endsWith( ".xml" ) )
        .flatMap( f -> {
          try {
            return Files.readAllLines( f ).stream().filter( l -> l.contains( "org.pentaho.reporting.platform.plugin." ) )
              .map( l -> f.getFileName() + ": " + l.trim() );
          } catch ( java.io.IOException e ) {
            throw new java.io.UncheckedIOException( e );
          }
        } )
        .collect( Collectors.toList() );
    }
    assertEquals( List.of(), found );
  }
}
