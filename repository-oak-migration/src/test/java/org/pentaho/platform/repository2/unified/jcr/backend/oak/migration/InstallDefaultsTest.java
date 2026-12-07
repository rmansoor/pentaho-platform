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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** CWBA-282: the migration tool's defaults read from a Pentaho server folder. */
public class InstallDefaultsTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private File install;

  private final ByteArrayOutputStream out = new ByteArrayOutputStream();

  private final List<String> prompts = new ArrayList<>();

  private final List<Integer> answering = new ArrayList<>();

  @Before
  public void setUp() throws IOException {
    install = tmp.newFolder( "pentaho-server" );
    write( "pentaho-solutions/system/jackrabbit/repository.xml", "<Repository/>" );
    write( "tomcat/conf/server.xml", "<Server port=\"8005\"><Service><Connector port=\"8080\"/>"
      + "<Connector port=\"${ajp.port}\"/></Service></Server>" );
    write( "tomcat/webapps/pentaho/WEB-INF/web.xml", "<web-app><context-param><param-name>hsqldb-databases"
      + "</param-name><param-value>sampledata@file:./data/hsqldb/sampledatadb,jackrabbit@file:./data/hsqldb/"
      + "jackrabbitdb</param-value></context-param></web-app>" );
    bundledContext( "password" );
    properties( "backend=jackrabbit2\n" );
  }

  private InstallDefaults defaults() {
    return new InstallDefaults( install, new PrintStream( out, true ), prompt -> {
      prompts.add( prompt );
      return "typed";
    }, answering::contains );
  }

  private Map<String, String> resolve( String... args ) {
    Map<String, String> given = new HashMap<>();
    given.put( "install", install.getPath() );
    for ( int i = 0; i < args.length; i += 2 ) {
      given.put( args[ i ], args[ i + 1 ] );
    }
    return defaults().resolve( given );
  }

  @Test
  public void bundledServerOnSegmentReadsHsqldbFilesDirectly() {
    properties( "backend=jackrabbit2\noak.store=segment\n" );
    Map<String, String> opts = resolve();
    String base = new File( install, "tomcat/bin/data/hsqldb/jackrabbitdb" ).toPath().normalize().toString();
    assertEquals( "jdbc:hsqldb:file:" + base + ";ifexists=true", opts.get( "source-url" ) );
    assertEquals( "org.hsqldb.jdbcDriver", opts.get( "source-driver" ) );
    assertEquals( "jcr_user", opts.get( "source-user" ) );
    assertEquals( "password", opts.get( "source-password" ) );
    assertEquals( new File( install, "pentaho-solutions/system/jackrabbit/oak" ).getPath(),
      opts.get( "target-segment" ) );
    assertEquals( new File( install, "pentaho-solutions/system/jackrabbit/repository.xml" ).getPath(),
      opts.get( "source-config" ) );
    assertEquals( new File( install, "pentaho-solutions/system/jackrabbit/repository" ).getPath(),
      opts.get( "source-home" ) );
    assertFalse( opts.containsKey( "install" ) );
    assertFalse( opts.containsKey( "target-url" ) );
  }

  @Test
  public void documentStoreOnHsqldbIsRefusedWithTheWayOut() {
    try {
      resolve();
      fail();
    } catch ( IllegalStateException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "oak.store=segment" ) );
    }
  }

  @Test
  public void documentStoreGoesIntoTheSameDatabase() throws IOException {
    context( "org.postgresql.Driver", "jdbc:postgresql://db:5432/jackrabbit", "jcr_user", "secret" );
    Map<String, String> opts = resolve();
    assertEquals( "jdbc:postgresql://db:5432/jackrabbit", opts.get( "source-url" ) );
    assertEquals( "jdbc:postgresql://db:5432/jackrabbit", opts.get( "target-url" ) );
    assertEquals( "jcr_user", opts.get( "target-user" ) );
    assertEquals( "secret", opts.get( "target-password" ) );
    assertNull( opts.get( "target-segment" ) );
  }

  @Test
  public void commandLineWins() throws IOException {
    context( "org.postgresql.Driver", "jdbc:postgresql://db:5432/jackrabbit", "jcr_user", "secret" );
    Map<String, String> opts = resolve( "target-segment", "/elsewhere", "source-user", "other" );
    assertEquals( "/elsewhere", opts.get( "target-segment" ) );
    assertNull( opts.get( "target-url" ) );
    assertEquals( "other", opts.get( "source-user" ) );
  }

  @Test
  public void passwordsAreNotTakenFromTheCommandLine() {
    try {
      resolve( "source-password", "x" );
      fail();
    } catch ( IllegalStateException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "--source-password" ) );
    }
  }

  @Test
  public void undecryptablePasswordIsAskedFor() throws IOException {
    properties( "oak.store=segment\n" );
    bundledContext( "ENC:not-decryptable-without-the-server-libraries" );
    Map<String, String> opts = resolve();
    assertEquals( "typed", opts.get( "source-password" ) );
    assertEquals( 1, prompts.size() );
  }

  @Test
  public void runningServerIsRefused() {
    properties( "oak.store=segment\n" );
    answering.add( 8080 );
    try {
      resolve();
      fail();
    } catch ( IllegalStateException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "stop the server first" ) );
    }
  }

  @Test
  public void portsComeFromServerXml() {
    assertEquals( List.of( 8005, 8080 ), defaults().serverPorts() );
  }

  @Test
  public void notAServerFolder() {
    try {
      new InstallDefaults( tmp.getRoot(), System.out, p -> null, p -> false ).resolve( new HashMap<>() );
      fail();
    } catch ( IllegalStateException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "not a Pentaho server folder" ) );
    }
  }

  @Test
  public void otherUrlsAreLeftAlone() {
    assertNull( defaults().hsqldbFileUrl( "jdbc:hsqldb:hsql://dbhost:9001/jackrabbit" ) );
    assertNull( defaults().hsqldbFileUrl( "jdbc:postgresql://localhost/jackrabbit" ) );
    assertNull( defaults().hsqldbFileUrl( "jdbc:hsqldb:hsql://localhost:9001/unknown" ) );
  }

  private void bundledContext( String password ) throws IOException {
    context( "org.hsqldb.jdbcDriver", "jdbc:hsqldb:hsql://localhost:9001/jackrabbit", "jcr_user", password );
  }

  private void context( String driver, String url, String user, String password ) throws IOException {
    write( "tomcat/webapps/pentaho/META-INF/context.xml", "<Context><Resource name=\"jdbc/Hibernate\" url=\"x\"/>"
      + "<Resource name=\"jdbc/jackrabbit\" auth=\"Container\" type=\"javax.sql.DataSource\" driverClassName=\""
      + driver + "\" url=\"" + url + "\" username=\"" + user + "\" password=\"" + password + "\"/></Context>" );
  }

  private void properties( String content ) {
    try {
      write( "pentaho-solutions/system/repository.spring.properties", content );
    } catch ( IOException e ) {
      throw new IllegalStateException( e );
    }
  }

  private void write( String path, String content ) throws IOException {
    File f = new File( install, path );
    f.getParentFile().mkdirs();
    Files.write( f.toPath(), content.getBytes( StandardCharsets.UTF_8 ) );
  }
}
