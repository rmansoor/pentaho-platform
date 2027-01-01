/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.email;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Properties;
import org.junit.After;
import org.junit.Test;

/** The brand in e-mails (CWBA-1486): sender name and footer line, Helix's own without a brand. */
public class EmailBrandTest {

  /** A brand for tests: name, sender name, footer (each may be null). */
  public static EmailBrand.Provider brand( String name, String sender, String footer ) {
    return new EmailBrand.Provider() {
      @Override
      public String productName() {
        return name;
      }

      @Override
      public String senderName() {
        return sender;
      }

      @Override
      public String footer() {
        return footer;
      }
    };
  }

  @After
  public void tearDown() {
    EmailBrand.setProvider( null );
  }

  @Test
  public void withoutABrandEmailsAreAsBefore() {
    EmailBrand.setProvider( brand( null, null, null ) );
    assertEquals( "Helix", EmailBrand.productName() );
    assertEquals( "Helix", EmailBrand.senderName( "{product}" ) );
    assertEquals( "Helix", EmailBrand.senderName( "!emailFromName!" ) );
    assertEquals( "Helix", EmailBrand.senderName( null ) );
    assertEquals( "Helix Scheduler", EmailBrand.senderName( "{product} Scheduler" ) );
    assertNull( EmailBrand.footer() );
    assertEquals( "Report attached.", EmailBrand.withFooter( "Report attached." ) );
    assertEquals( "from the Helix BI server", EmailBrand.product( "from the {product} BI server" ) );
  }

  @Test
  public void coreAloneHasNoBrand() {
    // the provider lives in the extensions module; core by itself finds none and stays Helix
    EmailBrand.setProvider( null );
    assertEquals( "Helix", EmailBrand.senderName( "{product}" ) );
    assertNull( EmailBrand.footer() );
  }

  @Test
  public void theSenderNameDefaultsToTheBrandName() {
    EmailBrand.setProvider( brand( "Lakeside Health Insights", null, null ) );
    assertEquals( "Lakeside Health Insights", EmailBrand.senderName( "{product}" ) );
    assertEquals( "Lakeside Health Insights", EmailBrand.senderName( null ) );
    assertEquals( "Lakeside Health Insights Scheduler", EmailBrand.senderName( "{product} Scheduler" ) );
  }

  @Test
  public void theBrandsSenderNameWinsOverItsName() {
    EmailBrand.setProvider( brand( "Acme Analytics", "Acme Reports", null ) );
    assertEquals( "Acme Reports", EmailBrand.senderName( "{product}" ) );
    assertEquals( "Acme Analytics", EmailBrand.productName() );
  }

  @Test
  public void aSenderNameSetInMailSettingsWins() {
    EmailBrand.setProvider( brand( "Acme Analytics", "Acme Reports", null ) );
    assertEquals( "Finance Team", EmailBrand.senderName( "Finance Team", "{product}" ) );
    assertEquals( "Acme Reports", EmailBrand.senderName( "", "{product}" ) );
    assertEquals( "Acme Reports", EmailBrand.senderName( "  ", "{product}" ) );
    assertEquals( "Acme Reports", EmailBrand.senderName( null, null ) );
  }

  @Test
  public void theFooterLineGoesUnderThePlainText() {
    EmailBrand.setProvider( brand( "Acme Analytics", null, "Sent by Acme Analytics." ) );
    assertEquals( "Report attached.\n\n-- \nSent by Acme Analytics.", EmailBrand.withFooter( "Report attached." ) );
    assertEquals( "Sent by Acme Analytics.", EmailBrand.withFooter( "" ) );
    assertNull( "no body stays no body", EmailBrand.withFooter( null ) );
  }

  @Test
  public void brandTextsNeverBreakHeadersOrLines() {
    // header injection through the sender name, or a footer of several lines
    EmailBrand.setProvider( brand( "Acme\r\nBcc: someone@example.com", "Acme\nX-Evil: 1", "line one\r\nline two\u0000" ) );
    assertEquals( "Acme X-Evil: 1", EmailBrand.senderName( "{product}" ) );
    assertEquals( "Acme Bcc: someone@example.com", EmailBrand.productName() );
    assertEquals( "line one line two", EmailBrand.footer() );
    assertFalse( EmailBrand.senderName( "{product}" ).contains( "\n" ) );
  }

  @Test
  public void aBrandThatFailsGivesHelix() {
    EmailBrand.setProvider( new EmailBrand.Provider() {
      @Override
      public String productName() {
        throw new IllegalStateException( "broken pack" );
      }

      @Override
      public String senderName() {
        throw new IllegalStateException( "broken pack" );
      }

      @Override
      public String footer() {
        throw new NoClassDefFoundError( "gone" );
      }
    } );
    assertEquals( "Helix", EmailBrand.senderName( "{product}" ) );
    assertEquals( "Body", EmailBrand.withFooter( "Body" ) );
  }

  @Test
  public void blankBrandTextsAreNone() {
    EmailBrand.setProvider( brand( " ", "\t", "" ) );
    assertEquals( "Helix", EmailBrand.senderName( "{product}" ) );
    assertNull( EmailBrand.footer() );
  }

  /** The bundles name the product with {product}: the default sender and the subscription text. */
  @Test
  public void theEmailBundlesUseTheProductPlaceholder() throws Exception {
    Path core = Paths.get( "src/main/resources/org/pentaho/platform/util/messages" );
    Path repository = Paths.get( "../repository/src/main/resources/org/pentaho/platform/repository/messages" );
    int checked = 0;
    for ( String lang : List.of( "", "_cn", "_de", "_fr", "_ja", "_zh_CN" ) ) {
      Properties p = load( core.resolve( "messages" + lang + ".properties" ) );
      assertEquals( "messages" + lang + " emailFromName", "{product}", p.getProperty( "emailFromName" ) );
      checked++;
      if ( Files.exists( repository ) ) {
        String s = load( repository.resolve( "messages" + lang + ".properties" ) )
          .getProperty( "SubscriptionExecute.EMAIL_BODY_MESSAGE" );
        assertTrue( "repository messages" + lang, s.contains( "{product}" ) && !s.contains( "Helix" ) );
        checked++;
      }
    }
    assertTrue( checked >= 6 );
  }

  private static Properties load( Path f ) throws Exception {
    Properties p = new Properties();
    try ( InputStream in = Files.newInputStream( f ) ) {
      p.load( in );
    }
    return p;
  }
}
