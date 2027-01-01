/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;
import org.junit.Test;

/**
 * CWBA-1485: the error pages name no product (white label): the "unavailable" page, the start-up failure page and
 * the action error template, and the texts they show. The start-up failure page shows when the server failed, so it
 * must not need the brand service.
 */
public class ErrorPagesTest {

  static final Path WEBAPP = BrandContractTest.REPO.resolve( "assemblies/pentaho-war/src/main/webapp" );
  static final Path UNAVAILABLE = WEBAPP.resolve( "unavailable.html" );
  static final Path INIT_FAILURE = WEBAPP.resolve( "jsp/InitFailure.jsp" );
  static final Path ACTION_ERROR = BrandContractTest.REPO.resolve(
    "assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/ui/templates/viewActionErrorTemplate.html" );
  static final Path JSP_BUNDLES = BrandContractTest.REPO.resolve(
    "extensions/src/main/resources/org/pentaho/platform/web/jsp/messages" );
  static final Path ENGINE_BUNDLES = BrandContractTest.REPO.resolve(
    "core/src/main/resources/org/pentaho/platform/engine/services/messages" );

  static final Pattern PRODUCT = Pattern.compile( "Helix|Pentaho|Hitachi|CrossWalk", Pattern.CASE_INSENSITIVE );

  /** The page as text: no comments (licence headers name their authors, not the product shown) and no JSP code. */
  static String shown( Path page ) throws Exception {
    return Files.readString( page )
      .replaceAll( "(?s)<!--.*?-->", "" )
      .replaceAll( "(?s)<%--.*?--%>", "" )
      // JSP code (imports, scriptlets, expressions): what it prints comes from the bundles, checked below
      .replaceAll( "(?s)<%.*?%>", "" )
      .replaceAll( "(?s)/\\*.*?\\*/", "" )
      .replaceAll( "(?m)//.*$", "" );
  }

  @Test
  public void thePagesNameNoProduct() throws Exception {
    for ( Path page : List.of( UNAVAILABLE, INIT_FAILURE, ACTION_ERROR ) ) {
      String text = shown( page )
        // code, not text: class and package names, and the server's own path
        .replaceAll( "org\\.pentaho\\.[\\w.]+", "" ).replaceAll( "\\bpentaho-[\\w-]+", "" ).replaceAll( "/pentaho(-style)?/", "/" );
      assertFalse( page.getFileName() + " names a product", PRODUCT.matcher( text ).find() );
    }
  }

  @Test
  public void theStartUpFailurePageDoesNotNeedTheBrand() throws Exception {
    String jsp = Files.readString( INIT_FAILURE );
    assertFalse( jsp.contains( "crosswalkdata.helix.brand" ) );
    assertFalse( jsp.contains( "BrandService" ) );
    assertFalse( jsp.contains( "SignInBrand" ) );
    // a text that can't be found still gives a title
    assertTrue( jsp.contains( "\"The server could not start\"" ) );
  }

  @Test
  public void theStartUpErrorsAreEscaped() throws Exception {
    String jsp = Files.readString( INIT_FAILURE );
    assertTrue( jsp.contains( "Encode.forHtml(String.valueOf(initializationErrorMessages.get(i)))" ) );
    assertFalse( jsp.contains( "<%=initializationErrorMessages.get(i)%>" ) );
  }

  @Test
  public void theirTextsNameNoProduct() throws Exception {
    for ( String lang : List.of( "", "_cn", "_de", "_fr", "_ja", "_zh_CN" ) ) {
      Properties jsp = load( JSP_BUNDLES.resolve( "messages" + lang + ".properties" ) );
      for ( String key : jsp.stringPropertyNames() ) {
        if ( key.startsWith( "InitFailure." ) ) {
          assertFalse( "jsp messages" + lang + " " + key, PRODUCT.matcher( jsp.getProperty( key ) ).find() );
        }
      }
      assertTrue( "jsp messages" + lang + " has InitFailure.TITLE", jsp.containsKey( "InitFailure.TITLE" ) );
      Properties engine = load( ENGINE_BUNDLES.resolve( "messages" + lang + ".properties" ) );
      for ( String key : List.of( "MessageFormatter.USER_START_ACTION", "MessageFormatter.RESPONSE_ERROR_HEADING",
        "MessageFormatter.ERROR_PAGE_TITLE", "MessageFormatter.USER_SERVER_VERSION" ) ) {
        String v = engine.getProperty( key );
        if ( v != null ) {
          assertFalse( "engine messages" + lang + " " + key + ": " + v, PRODUCT.matcher( v ).find() );
        }
      }
    }
  }

  private static Properties load( Path f ) throws Exception {
    Properties p = new Properties();
    try ( InputStream in = Files.newInputStream( f ) ) {
      p.load( in );
    }
    return p;
  }
}
