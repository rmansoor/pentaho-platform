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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.migration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * A source with no Jackrabbit 2 repository (a server that never ran on it): the tool says there is nothing to migrate
 * and exits with {@link JackrabbitToOakMigration#NOTHING_TO_MIGRATE}, instead of failing on Jackrabbit's lock file with
 * a stack trace.
 */
public class NothingToMigrateTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void noHomeOrNoWorkspacesIsNothingToMigrate() throws Exception {
    File missing = new File( tmp.getRoot(), "repository" );
    assertNotNull( JackrabbitToOakMigration.noJackrabbit2( missing ) );
    File empty = tmp.newFolder( "empty" );
    assertNotNull( JackrabbitToOakMigration.noJackrabbit2( empty ) );
    // a workspaces folder without any workspace.xml: still nothing Jackrabbit 2 ever wrote
    assertTrue( new File( empty, "workspaces/default" ).mkdirs() );
    String message = JackrabbitToOakMigration.noJackrabbit2( empty );
    assertNotNull( message );
    assertTrue( message, message.contains( "nothing to migrate" ) );
    assertTrue( message, message.contains( empty.getAbsolutePath() ) );
  }

  @Test
  public void aWorkspaceIsSomethingToMigrate() throws Exception {
    File home = tmp.newFolder( "jackrabbit" );
    File workspace = new File( home, "workspaces/default" );
    assertTrue( workspace.mkdirs() );
    Files.write( new File( workspace, "workspace.xml" ).toPath(), "<Workspace/>".getBytes( StandardCharsets.UTF_8 ) );
    assertNull( JackrabbitToOakMigration.noJackrabbit2( home ) );
  }

  /** The command line with explicit options and --check: a clear line and exit code 3, nothing created. */
  @Test
  public void checkOnASourceWithoutJackrabbit2() throws Exception {
    File home = new File( tmp.getRoot(), "pentaho-solutions/system/jackrabbit/repository" );
    File config = tmp.newFile( "repository.xml" );
    String said = expectNothingToMigrate( "--source-config", config.getPath(), "--source-home", home.getPath(),
      "--check" );
    assertTrue( said, said.contains( "No Jackrabbit 2 repository in " + home.getAbsolutePath() ) );
    assertFalse( "nothing may be created in the source", home.exists() );
  }

  /**
   * What migrate-repository.sh runs (--install, no --check) on a new install, which has no Jackrabbit 2 repository:
   * the tool says so before describing a run or asking to start one.
   */
  @Test
  public void installOnANewServerSaysSoBeforeAsking() throws Exception {
    File install = tmp.newFolder( "pentaho-server" );
    write( install, "pentaho-solutions/system/jackrabbit/repository.xml", "<Repository/>" );
    write( install, "pentaho-solutions/system/repository.spring.properties", "backend=oak\noak.store=segment\n" );
    write( install, "tomcat/conf/server.xml",
      "<Server port=\"1\"><Service><Connector port=\"2\"/></Service></Server>" );
    write( install, "tomcat/webapps/pentaho/WEB-INF/web.xml", "<web-app><context-param><param-name>hsqldb-databases"
      + "</param-name><param-value>jackrabbit@file:./data/hsqldb/jackrabbitdb</param-value></context-param>"
      + "</web-app>" );
    write( install, "tomcat/webapps/pentaho/META-INF/context.xml", "<Context><Resource name=\"jdbc/jackrabbit\" "
      + "auth=\"Container\" type=\"javax.sql.DataSource\" driverClassName=\"org.hsqldb.jdbcDriver\" "
      + "url=\"jdbc:hsqldb:hsql://localhost:9001/jackrabbit\" username=\"jcr_user\" password=\"password\"/>"
      + "</Context>" );
    String said = expectNothingToMigrate( "--install", install.getPath() );
    File home = new File( install, "pentaho-solutions/system/jackrabbit/repository" );
    assertTrue( said, said.contains( "No Jackrabbit 2 repository in " + home.getAbsolutePath() ) );
    assertFalse( said, said.contains( "Nothing done." ) );
    assertFalse( "nothing may be created", home.exists() );
    assertFalse( "nothing may be created", new File( install, "pentaho-solutions/system/jackrabbit/oak" ).exists() );
  }

  /** Runs the tool's main in its own JVM (it calls System.exit), stdin closed; returns what it printed. */
  private String expectNothingToMigrate( String... args ) throws Exception {
    File err = tmp.newFile();
    File out = tmp.newFile();
    String java = new File( System.getProperty( "java.home" ), "bin/java" ).getPath();
    java.util.List<String> command = new java.util.ArrayList<>( Arrays.asList( java, "-cp",
      System.getProperty( "java.class.path" ), JackrabbitToOakMigration.class.getName() ) );
    command.addAll( Arrays.asList( args ) );
    Process p = new ProcessBuilder( command ).redirectError( err ).redirectOutput( out ).start();
    p.getOutputStream().close();
    assertTrue( "the tool did not end", p.waitFor( 2, TimeUnit.MINUTES ) );
    String said = new String( Files.readAllBytes( err.toPath() ), StandardCharsets.UTF_8 )
      + new String( Files.readAllBytes( out.toPath() ), StandardCharsets.UTF_8 );
    assertEquals( said, JackrabbitToOakMigration.NOTHING_TO_MIGRATE, p.exitValue() );
    assertTrue( said, said.contains( "nothing to migrate" ) );
    assertFalse( said, said.contains( "Exception" ) );
    return said;
  }

  private static void write( File root, String path, String content ) throws Exception {
    File f = new File( root, path );
    assertTrue( f.getParentFile().isDirectory() || f.getParentFile().mkdirs() );
    Files.write( f.toPath(), content.getBytes( StandardCharsets.UTF_8 ) );
  }
}
