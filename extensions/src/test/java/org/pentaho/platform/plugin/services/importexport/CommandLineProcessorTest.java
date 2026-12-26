/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU Lesser General Public License, version 2.1 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU Lesser General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/old-licenses/lgpl-2.1.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU Lesser General Public License for more details.
 *
 *
 * Copyright (c) 2002-2021 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.plugin.services.importexport;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.Collection;

import com.sun.net.httpserver.HttpServer;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;
import org.apache.commons.cli.UnrecognizedOptionException;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang.reflect.FieldUtils;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;
import org.mockito.MockedStatic;
import org.pentaho.platform.engine.core.output.MultiOutputStream;
import org.pentaho.platform.plugin.services.importexport.CommandLineProcessor.RequestType;
import org.pentaho.platform.plugin.services.messages.Messages;

import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.nullable;
import static org.mockito.Mockito.when;


@FixMethodOrder( MethodSorters.NAME_ASCENDING )
public class CommandLineProcessorTest extends Assert {

  private static final PrintStream CONSOLE_OUT = System.out;
  private static final ByteArrayOutputStream CONSOLE_BUFFER = new ByteArrayOutputStream();
  private static boolean brokenConstructor = false;

  private static final String[] ARGS_INVALID = {
    "--import",
    "--url=http://localhost:8080/pentaho",
    "--username=admin",
    "--password=password",
    "-charset=UTF-8",
    "--path=/home/admin/2w",
    "--file-path=D:/test.zip",
    "--overwrite=true",
    "--retainOwnership=true",
    "--permission=false"
  };

  @BeforeClass
  public static void setUp() throws Exception {
    OutputStream multiOut = new MultiOutputStream( new OutputStream[] { CONSOLE_BUFFER, CONSOLE_OUT } );

    PrintStream ps = new PrintStream( multiOut );
    System.setOut( ps );
  }

  @AfterClass
  public static void tearDown() throws Exception {
    System.setOut( CONSOLE_OUT );
  }

  @Before
  public void before() {
    CONSOLE_BUFFER.reset();
  }

  private void testRequestType( String keyKey, String nameKey, RequestType rt ) throws ParseException {
    CommandLineProcessor clp = createCommandLineProcessor( keyKey, nameKey );
    assertEquals( rt, clp.getRequestType() );
  }

  private CommandLineProcessor createCommandLineProcessor( String keyKey, String nameKey ) throws ParseException {
    return new CommandLineProcessor( new String[] { getOption( "-", keyKey ), getOption( "--", nameKey ) } );
  }

  private String getOption( String key ) {
    return getOption( "", key );
  }

  private String getOption( String prefix, String key ) {
    if ( key == null ) {
      return "";
    }
    return prefix + key;
  }

  @Test
  public void get001ConstructorTest() throws ParseException {
    try {
      testRequestType( "h", null, RequestType.HELP );
      testRequestType( "rest", null, RequestType.REST );
      testRequestType( "backup", null, RequestType.BACKUP );
      testRequestType( "restore", null, RequestType.RESTORE );
      testRequestType( "i", null, RequestType.IMPORT );
      testRequestType( "e", null, RequestType.EXPORT );

      testRequestType( null, "help", RequestType.HELP );
      testRequestType( null, "rest", RequestType.REST );
      testRequestType( null, "backup", RequestType.BACKUP );
      testRequestType( null, "restore", RequestType.RESTORE );
      testRequestType( null, "import", RequestType.IMPORT );
      testRequestType( null, "export", RequestType.EXPORT );

      try {
        createCommandLineProcessor( null, null );
        fail();
      } catch ( ParseException e ) {
        // expected
      }

    } catch ( Exception e ) {
      brokenConstructor = true;
      throw e;
    }
  }

  private static void depensOnConstructor() {
    if ( brokenConstructor ) {
      throw new RuntimeException( "Constructor 'CommandLineProcessor' broken" );
    }
  }

  @Test
  public void get002PrintHelpTest() throws IllegalAccessException {
    CommandLineProcessor.printHelp();

    String help = CONSOLE_BUFFER.toString();

    Options options = (Options) FieldUtils.readDeclaredStaticField( CommandLineProcessor.class, "options", true );
    @SuppressWarnings( "unchecked" )
    Collection<Option> optionCollection = options.getOptions();
    for ( Option option : optionCollection ) {
      if ( !help.contains( "-" + option.getOpt() ) ) {
        fail();
      }
    }
  }

  @Test
  public void get003WriteFiletest() throws Exception {
    String exception = "Throw exception on purpose to test the writeFile() method.";

    try ( MockedStatic<ClientBuilder> builderMock = mockStatic( ClientBuilder.class ) ) {
      ClientBuilder mockBuilder = mock( ClientBuilder.class, RETURNS_SELF );
      Client mockClient = mock( Client.class );
      when( mockClient.target( nullable( String.class ) ) ).thenThrow( new RuntimeException( exception ) );
      when( mockBuilder.build() ).thenReturn( mockClient );
      builderMock.when( ClientBuilder::newBuilder ).thenReturn( mockBuilder );

      File file = File.createTempFile( "CommandLineProcessorTest", ".log" );

      String[] unknownHostUrl = {
        "--import",
        "--url=http://test/pentaho",
        "--username=admin",
        "--password=password",
        "--path=/test/test/test",
        "--file-path=" + file.getAbsolutePath(),
        "--logfile=" + file.getAbsolutePath()};

      //When an unknown host URL is used with an import, the private method writeFile() is called.
      CommandLineProcessor.main( unknownHostUrl );
      try {
        assertEquals( exception, FileUtils.readFileToString( file ) );
      } finally {
        file.delete();
      }
      assertTrue( CONSOLE_BUFFER.toString().contains( exception ) );
    }
  }

  @Test
  public void get004GetOptionValueTest() throws ParseException {
    depensOnConstructor();

    String requestType = getOption( "-", "i" );
    String shortOption = getOption( "u" );
    String longOption = getOption( "username" );

    CommandLineProcessor clp = new CommandLineProcessor( new String[] { requestType, "-" + shortOption + "=value" } );
    assertEquals( "value", clp.getOptionValue( shortOption, false, true ) );
    assertEquals( "value", clp.getOptionValue( longOption, false, true ) );
    assertNull( clp.getOptionValue( "wrongKey", false, true ) );
    try {
      assertNull( clp.getOptionValue( "wrongKey", true, true ) );
      fail();
    } catch ( ParseException e ) {
      // expected
    }

    try {
      assertNull( clp.getOptionValue( "wrongKey", false, false ) );
      fail();
    } catch ( ParseException e ) {
      // expected
    }

    assertEquals( "value", clp.getOptionValue( longOption, false, true ) );
    assertNull( clp.getOptionValue( "wrongKey", false, true ) );
    try {
      assertNull( clp.getOptionValue( "wrongKey", true, true ) );
      fail();
    } catch ( ParseException e ) {
      // expected
    }

    try {
      assertNull( clp.getOptionValue( "wrongKey", false, false ) );
      fail();
    } catch ( ParseException e ) {
      // expected
    }
  }

  @Test
  public void testInvalidCharset() throws Exception {
    CommandLineProcessor.main( ARGS_INVALID );
    Assert.assertEquals( IllegalArgumentException.class, CommandLineProcessor.getException().getClass() );
  }

  @Test
  public void testInvalidArgument1() throws Exception {
    String[] invalid = { "--import", "--foo=wibble" };
    CommandLineProcessor.main( invalid );
    Assert.assertEquals( UnrecognizedOptionException.class, CommandLineProcessor.getException().getClass() );
  }

  @Test
  public void testInvalidArgument2() throws Exception {
    String[] invalid = { "--import", "-boo=foo" };
    CommandLineProcessor.main( invalid );
    Assert.assertEquals( UnrecognizedOptionException.class, CommandLineProcessor.getException().getClass() );
  }

  // ---------------------------------------------------------------------------------------------------------------
  // Requests sent to a stub server
  // ---------------------------------------------------------------------------------------------------------------

  private static final class Recorded {
    String method;
    String rawPath;
    String rawQuery;
    Map<String, List<String>> headers = new java.util.TreeMap<>( String.CASE_INSENSITIVE_ORDER );
    byte[] body;

    String header( String name ) {
      List<String> values = headers.get( name );
      return values == null ? null : values.get( 0 );
    }
  }

  private HttpServer server;
  private final List<Recorded> requests = new CopyOnWriteArrayList<>();
  private volatile int responseStatus = 200;
  private volatile byte[] responseBody = new byte[0];

  private final List<String> tokenRequestQueries = new CopyOnWriteArrayList<>();
  private volatile String csrfToken;

  private String startStub() throws Exception {
    stopStub();
    requests.clear();
    tokenRequestQueries.clear();
    server = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
    server.createContext( "/", exchange -> {
      if ( exchange.getRequestURI().getRawPath().endsWith( "/api/csrf/token" ) ) {
        // our CSRF layer's token endpoint: protection is off unless a test sets a token
        tokenRequestQueries.add( exchange.getRequestURI().getRawQuery() );
        exchange.getRequestBody().readAllBytes();
        if ( csrfToken != null ) {
          exchange.getResponseHeaders().add( "X-CSRF-HEADER", "X-CSRF-TOKEN" );
          exchange.getResponseHeaders().add( "X-CSRF-TOKEN", csrfToken );
          exchange.sendResponseHeaders( 200, -1 );
        } else {
          exchange.sendResponseHeaders( 204, -1 );
        }
        exchange.close();
        return;
      }
      Recorded r = new Recorded();
      r.method = exchange.getRequestMethod();
      r.rawPath = exchange.getRequestURI().getRawPath();
      r.rawQuery = exchange.getRequestURI().getRawQuery();
      exchange.getRequestHeaders().forEach( ( k, v ) -> r.headers.put( k, new ArrayList<>( v ) ) );
      r.body = exchange.getRequestBody().readAllBytes();
      requests.add( r );
      byte[] out = responseBody;
      exchange.sendResponseHeaders( responseStatus, out.length == 0 ? -1 : out.length );
      if ( out.length > 0 ) {
        exchange.getResponseBody().write( out );
      }
      exchange.close();
    } );
    server.start();
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/pentaho";
  }

  @After
  public void stopStub() {
    if ( server != null ) {
      server.stop( 0 );
      server = null;
    }
  }

  @Before
  public void resetStub() {
    responseStatus = 200;
    responseBody = new byte[0];
    csrfToken = null;
  }

  private static String basic( String user, String password ) {
    return "Basic " + Base64.getEncoder().encodeToString( ( user + ":" + password ).getBytes( StandardCharsets.UTF_8 ) );
  }

  /** Splits a multipart body into name -> {part headers, content}. */
  private static Map<String, String[]> parts( Recorded r ) {
    String contentType = r.header( "Content-Type" );
    String boundary = contentType.substring( contentType.indexOf( "boundary=" ) + 9 ).replace( "\"", "" );
    String body = new String( r.body, StandardCharsets.ISO_8859_1 );
    Map<String, String[]> result = new java.util.LinkedHashMap<>();
    for ( String chunk : body.split( "--" + java.util.regex.Pattern.quote( boundary ) ) ) {
      int split = chunk.indexOf( "\r\n\r\n" );
      if ( split < 0 ) {
        continue;
      }
      String head = chunk.substring( 0, split );
      String content = chunk.substring( split + 4 );
      if ( content.endsWith( "\r\n" ) ) {
        content = content.substring( 0, content.length() - 2 );
      }
      java.util.regex.Matcher m = java.util.regex.Pattern.compile( "[ ;]name=\"([^\"]*)\"" ).matcher( head );
      assertTrue( head, m.find() );
      result.put( m.group( 1 ), new String[] { head, content } );
    }
    return result;
  }

  private static void resetErrorMessage() throws Exception {
    FieldUtils.writeDeclaredStaticField( CommandLineProcessor.class, "errorMessage", null, true );
  }

  @Test
  public void get005ImportSendsSameRequestAndParts() throws Exception {
    String url = startStub();
    File zip = File.createTempFile( "clp-import", ".zip" );
    FileUtils.writeStringToFile( zip, "zip-content", StandardCharsets.UTF_8 );
    File log = File.createTempFile( "clp-import", ".log" );
    try {
      CommandLineProcessor.main( new String[] { "--import", "--url=" + url, "--username=admin", "--password=password",
        "--path=/public/test", "--file-path=" + zip.getAbsolutePath(), "--logfile=" + log.getAbsolutePath(),
        "--overwrite=true", "--permission=true" } );
      assertNull( CommandLineProcessor.getException() );

      assertEquals( 1, requests.size() );
      Recorded r = requests.get( 0 );
      assertEquals( "POST", r.method );
      assertEquals( "/pentaho/api/repo/files/import", r.rawPath );
      assertNull( r.rawQuery );
      assertEquals( basic( "admin", "password" ), r.header( "Authorization" ) );
      assertTrue( r.header( "Content-Type" ), r.header( "Content-Type" ).startsWith( "multipart/form-data" ) );

      Map<String, String[]> p = parts( r );
      assertEquals( new java.util.TreeSet<>( java.util.Arrays.asList( "importDir", "overwriteAclPermissions",
        "retainOwnership", "charSet", "applyAclPermissions", "fileUpload", "fileNameOverride" ) ),
        new java.util.TreeSet<>( p.keySet() ) );
      assertEquals( "/public/test", p.get( "importDir" )[1] );
      assertEquals( "true", p.get( "overwriteAclPermissions" )[1] );
      assertEquals( "false", p.get( "retainOwnership" )[1] );
      assertEquals( "UTF-8", p.get( "charSet" )[1] );
      assertEquals( "true", p.get( "applyAclPermissions" )[1] );
      assertEquals( zip.getName(), p.get( "fileNameOverride" )[1] );
      assertEquals( "zip-content", p.get( "fileUpload" )[1] );
      assertTrue( p.get( "fileUpload" )[0], p.get( "fileUpload" )[0].contains( "filename=\"" + zip.getName() + "\"" ) );
      assertTrue( p.get( "importDir" )[0], p.get( "importDir" )[0].contains( "Content-Type: multipart/form-data" ) );
      assertTrue( p.get( "charSet" )[0], p.get( "charSet" )[0].contains( "Content-Type: text/plain" ) );

      // success message goes to the console and the log file
      String success = Messages.getInstance().getString( "CommandLineProcessor.INFO_IMPORT_SUCCESSFUL" );
      assertTrue( CONSOLE_BUFFER.toString().contains( success ) );
      assertTrue( FileUtils.readFileToString( log, StandardCharsets.UTF_8 ).contains( success ) );
    } finally {
      zip.delete();
      log.delete();
    }
  }

  @Test
  public void get006ExportWritesZipToFile() throws Exception {
    String url = startStub();
    byte[] zipBytes = { 'P', 'K', 3, 4, 0, 1, 2, (byte) 0xFF, (byte) 0x80 };
    responseBody = zipBytes;
    File out = File.createTempFile( "clp-export", ".zip" );
    try {
      CommandLineProcessor.main( new String[] { "--export", "--url=" + url, "--username=admin", "--password=password",
        "--path=/public/test", "--file-path=" + out.getAbsolutePath(), "--withManifest=false" } );
      assertNull( CommandLineProcessor.getException() );

      assertArrayEquals( zipBytes, FileUtils.readFileToByteArray( out ) );
      assertEquals( 1, requests.size() );
      Recorded r = requests.get( 0 );
      assertEquals( "GET", r.method );
      assertTrue( r.rawPath, r.rawPath.startsWith( "/pentaho/api/repo/files/" ) );
      assertTrue( r.rawPath, r.rawPath.endsWith( "/download" ) );
      assertEquals( "withManifest=false", r.rawQuery );
      assertEquals( "text/html", r.header( "Accept" ) );
      assertEquals( "multipart/form-data", r.header( "Content-Type" ) );
      assertEquals( basic( "admin", "password" ), r.header( "Authorization" ) );
    } finally {
      out.delete();
    }
  }

  @Test
  public void get007BackupSendsAuthorizationCheckThenDownload() throws Exception {
    String url = startStub();
    responseBody = "true".getBytes( StandardCharsets.UTF_8 );
    File out = File.createTempFile( "clp-backup", ".zip" );
    try {
      CommandLineProcessor.main( new String[] { "--backup", "--url=" + url, "--username=admin",
        "--password=password", "--file-path=" + out.getAbsolutePath() } );
      assertNull( CommandLineProcessor.getException() );

      assertEquals( 2, requests.size() );
      assertEquals( "/pentaho/api/authorization/action/isauthorized", requests.get( 0 ).rawPath );
      assertEquals( "authAction=org.pentaho.security.administerSecurity", requests.get( 0 ).rawQuery );
      Recorded backup = requests.get( 1 );
      assertEquals( "GET", backup.method );
      assertEquals( "/pentaho/api/repo/files/backup", backup.rawPath );
      assertEquals( "application/x-www-form-urlencoded", backup.header( "Content-Type" ) );
      assertEquals( "text/html", backup.header( "Accept" ) );
      for ( Recorded r : requests ) {
        assertEquals( basic( "admin", "password" ), r.header( "Authorization" ) );
      }
    } finally {
      out.delete();
    }
  }

  @Test
  public void get008RestSendsEmptyTextXmlPut() throws Exception {
    String url = startStub();
    CommandLineProcessor.main( new String[] { "--rest", "--url=" + url, "--username=admin", "--password=password",
      "--path=/public/test", "--service=delete", "--params=abc" } );
    assertNull( CommandLineProcessor.getException() );
    assertEquals( 1, requests.size() );
    Recorded r = requests.get( 0 );
    assertEquals( "PUT", r.method );
    assertTrue( r.rawPath, r.rawPath.endsWith( "/delete" ) );
    assertEquals( "params=abc", r.rawQuery );
    assertEquals( "text/xml", r.header( "Content-Type" ) );
    assertEquals( 0, r.body.length );
  }

  @Test
  public void get009BasicAuthIsRegisteredByConfigureClient() throws Exception {
    String url = startStub();
    final boolean[] called = { false };
    CommandLineProcessor clp = new CommandLineProcessor( new String[] { "--export", "--username=admin",
      "--password=password" } ) {
      @Override
      protected void configureClient( ClientBuilder builder ) throws ParseException,
        org.pentaho.di.core.exception.KettleException {
        called[ 0 ] = true;
        super.configureClient( builder );
      }
    };
    ClientBuilder builder = ClientBuilder.newBuilder();
    clp.configureClient( builder );
    assertTrue( called[ 0 ] );
    Client client = builder.build();
    try {
      client.target( url + "/api/anything" ).request().get().close();
    } finally {
      client.close();
    }
    // preemptive: the header is on the first and only request, with no 401 challenge round trip
    assertEquals( 1, requests.size() );
    assertEquals( basic( "admin", "password" ), requests.get( 0 ).header( "Authorization" ) );
  }

  @Test
  public void get009bCsrfTokenIsFetchedForTheRequestUrlAndSent() throws Exception {
    String url = startStub();
    csrfToken = "the-token";
    File zip = File.createTempFile( "clp-import", ".zip" );
    try {
      CommandLineProcessor.main( new String[] { "--import", "--url=" + url, "--username=admin",
        "--password=password", "--path=/public/test", "--file-path=" + zip.getAbsolutePath() } );
      assertNull( CommandLineProcessor.getException() );
      assertEquals( 1, tokenRequestQueries.size() );
      assertEquals( "url=" + java.net.URLEncoder.encode( url + "/api/repo/files/import", StandardCharsets.UTF_8 ),
        tokenRequestQueries.get( 0 ) );
      assertEquals( 1, requests.size() );
      assertEquals( "the-token", requests.get( 0 ).header( "X-csrf-token" ) );
    } finally {
      zip.delete();
    }
  }

  @Test
  public void get010ForbiddenOnImport() throws Exception {
    String url = startStub();
    responseStatus = 403;
    resetErrorMessage();
    File zip = File.createTempFile( "clp-import", ".zip" );
    try {
      CommandLineProcessor.main( new String[] { "--import", "--url=" + url, "--username=admin",
        "--password=password", "--path=/public/test", "--file-path=" + zip.getAbsolutePath() } );
      assertNull( CommandLineProcessor.getException() );
      String expected = Messages.getInstance().getErrorString( "CommandLineProcessor.ERROR_0007_FORBIDDEN",
        "/public/test" );
      assertEquals( expected, CommandLineProcessor.getErrorMessage() );
      assertTrue( CONSOLE_BUFFER.toString().contains( expected ) );
    } finally {
      zip.delete();
    }
  }

  @Test
  public void get011UnauthorizedAndServerErrorOnImportKeepNoMessage() throws Exception {
    // as on the previous client, only 200, 403 and 404 set a message; other statuses leave it unset
    File zip = File.createTempFile( "clp-import", ".zip" );
    try {
      for ( int status : new int[] { 401, 500 } ) {
        String url = startStub();
        responseStatus = status;
        resetErrorMessage();
        CONSOLE_BUFFER.reset();
        CommandLineProcessor.main( new String[] { "--import", "--url=" + url, "--username=admin",
          "--password=password", "--path=/public/test", "--file-path=" + zip.getAbsolutePath() } );
        assertNull( CommandLineProcessor.getErrorMessage() );
        assertFalse( CONSOLE_BUFFER.toString().contains(
          Messages.getInstance().getString( "CommandLineProcessor.INFO_IMPORT_SUCCESSFUL" ) ) );
        assertEquals( 1, requests.size() );
      }
    } finally {
      zip.delete();
    }
  }

  @Test
  public void get012UnauthorizedAndServerErrorOnBackupAreReported() throws Exception {
    File out = File.createTempFile( "clp-backup", ".zip" );
    try {
      for ( int status : new int[] { 401, 403, 500 } ) {
        String url = startStub();
        responseStatus = status;
        CommandLineProcessor.main( new String[] { "--backup", "--url=" + url, "--username=admin",
          "--password=password", "--file-path=" + out.getAbsolutePath() } );
        assertTrue( String.valueOf( CommandLineProcessor.getException() ),
          CommandLineProcessor.getException() instanceof WebApplicationException );
        assertEquals( status,
          ( (WebApplicationException) CommandLineProcessor.getException() ).getResponse().getStatus() );
      }
    } finally {
      out.delete();
    }
  }

  @Test
  public void get013ExportForbiddenAndNotFound() throws Exception {
    File out = File.createTempFile( "clp-export", ".zip" );
    try {
      String url = startStub();
      responseStatus = 403;
      CommandLineProcessor.main( new String[] { "--export", "--url=" + url, "--username=admin",
        "--password=password", "--path=/public/test", "--file-path=" + out.getAbsolutePath() } );
      assertEquals( Messages.getInstance().getErrorString( "CommandLineProcessor.ERROR_0007_FORBIDDEN",
        "/public/test" ), CommandLineProcessor.getErrorMessage() );

      url = startStub();
      responseStatus = 404;
      CommandLineProcessor.main( new String[] { "--export", "--url=" + url, "--username=admin",
        "--password=password", "--path=/public/test", "--file-path=" + out.getAbsolutePath() } );
      assertEquals( Messages.getInstance().getErrorString( "CommandLineProcessor.ERROR_0004_UNKNOWN_SOURCE",
        "/public/test" ), CommandLineProcessor.getErrorMessage() );
    } finally {
      out.delete();
    }
  }
}
