/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Keycloak themes made from a brand pack: a JAR the administrator copies to Keycloak's providers folder and picks for
 * the realm. One theme, {@value #NAME}, so a newer JAR replaces the older one, with these types:
 * <ul>
 *   <li>login (CWBA-1496): parent keycloak.v2, as the CrossWalk portal theme (CWDI-132): a style sheet on top of
 *   keycloak.v2's, the logo, a favicon and the product name in the messages;</li>
 *   <li>account (CWBA-1512): parent keycloak.v3 (the account console): a style sheet, the logo, the favicon and the
 *   name as the page title, all through keycloak.v3's theme properties.</li>
 *   <li>email (CWBA-1513): parent keycloak: only the HTML layout (html/template.ftl) is replaced, with the e-mail logo,
 *   the colours, the name and the footers; each e-mail's text stays Keycloak's.</li>
 * </ul>
 * Keycloak's own pages and scripts are not changed (no .ftl files but the e-mail layout).
 * <p>
 * Everything written comes from checked fields: colours #rrggbb from {@link BrandTokens}, fonts from the fixed list or
 * the pack's WOFF2 files, the name HTML escaped and quoted for Java's MessageFormat, the logos PNG (SVG logos drawn).
 * The JAR is the same bytes for the same pack (fixed times, sorted entries).
 */
public final class BrandKeycloakTheme {

  public static final String NAME = "helix-brand";
  static final String BASE = "theme/" + NAME + "/login/";
  static final String ACCOUNT = "theme/" + NAME + "/account/";
  static final String EMAIL = "theme/" + NAME + "/email/";
  /** For e-mails when the pack names no font from the fixed list: fonts e-mail programs have. */
  static final String EMAIL_FONTS = "system-ui, -apple-system, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif";
  /** Zip entry times: fixed and without a time zone, so the same pack gives the same JAR anywhere. */
  private static final java.time.LocalDateTime TIME = java.time.LocalDateTime.of( 2000, 1, 1, 0, 0 );

  private BrandKeycloakTheme() {
  }

  /**
   * @param pack     the pack (the published one, a kept revision or the draft; the Helix default gives Helix's look)
   * @param tokenMap token-map-v1.json
   * @param label    for the comment in theme.properties, e.g. "acme revision 3 (a1b2c3d4)"; [A-Za-z0-9 ().-] kept
   */
  public static byte[] build( BrandPack pack, JsonNode tokenMap, String label ) throws IOException {
    JsonNode b = pack.brand();
    Map<String, byte[]> files = new TreeMap<>();
    BrandTokens t = BrandTokens.of( b, tokenMap );
    boolean dark = t.changes( "dark" ) || pack.isDefault();

    byte[] logo = png( pack, first( b, "wordmarkLight", "mark" ) );
    byte[] logoDark = png( pack, first( b, "wordmarkDark", "wordmarkLight", "mark" ) );
    byte[] favicon = png( pack, first( b, "favicon", "mark" ) );
    boolean withLogoDark = logoDark != null && dark;
    // the account console's top bar is the rail colour, dark in both themes: the logo made for dark backgrounds
    byte[] railLogo = png( pack, first( b, "wordmarkDark", "mark", "wordmarkLight" ) );

    JsonNode sans = b.path( "fonts" ).path( "sans" );
    Map<String, byte[]> fonts = new TreeMap<>();
    if ( sans.isObject() ) {
      for ( JsonNode f : sans.path( "files" ) ) {
        byte[] bytes = pack.file( f.asText() );
        if ( bytes != null && BrandFont.check( f.asText(), bytes ).isEmpty() ) {
          fonts.put( f.asText().substring( "fonts/".length() ), bytes );
        }
      }
    }
    List<String> fontFiles = new ArrayList<>( fonts.keySet() );

    // each theme type serves its own resources, so both get the images and fonts
    if ( logo != null ) {
      files.put( BASE + "resources/img/logo.png", logo );
    }
    if ( withLogoDark ) {
      files.put( BASE + "resources/img/logo-dark.png", logoDark );
    }
    if ( railLogo != null ) {
      files.put( ACCOUNT + "resources/img/logo.png", railLogo );
    }
    for ( String base : List.of( BASE, ACCOUNT ) ) {
      if ( favicon != null ) {
        files.put( base + "resources/img/favicon.ico", ico( favicon ) );
      }
      fonts.forEach( ( n, bytes ) -> files.put( base + "resources/fonts/" + n, bytes ) );
    }

    boolean wordmark = first( b, "wordmarkLight" ) != null;
    String common = common( t, dark, sans, fontFiles );
    files.put( BASE + "resources/css/" + NAME + ".css", ( common + login( logo != null, withLogoDark, wordmark ) )
      .getBytes( StandardCharsets.UTF_8 ) );
    files.put( BASE + "theme.properties", properties( label, dark ).getBytes( StandardCharsets.ISO_8859_1 ) );
    for ( Map.Entry<String, String> m : names( b ).entrySet() ) {
      files.put( BASE + "messages/messages_" + m.getKey() + ".properties", messages( m.getValue() )
        .getBytes( StandardCharsets.ISO_8859_1 ) );
    }
    files.put( ACCOUNT + "resources/css/" + NAME + ".css", ( common + account() )
      .getBytes( StandardCharsets.UTF_8 ) );
    files.put( ACCOUNT + "theme.properties", accountProperties( label, b, dark, railLogo != null, favicon != null )
      .getBytes( StandardCharsets.ISO_8859_1 ) );

    byte[] emailLogo = png( pack, first( b, "email", "wordmarkLight", "mark" ) );
    if ( emailLogo != null ) {
      files.put( EMAIL + "resources/img/logo.png", emailLogo );
    }
    Map<String, Map<String, String>> mails = emailMessages( b );
    Map<String, String> en = mails.get( "en" );
    files.put( EMAIL + "html/template.ftl", emailTemplate( t, sans, emailLogo != null,
      en.containsKey( "helixBrandEmailFooter" ), en.containsKey( "helixBrandLegalFooter" ) )
      .getBytes( StandardCharsets.UTF_8 ) );
    files.put( EMAIL + "theme.properties", emailThemeProperties( label ).getBytes( StandardCharsets.ISO_8859_1 ) );
    for ( Map.Entry<String, Map<String, String>> m : mails.entrySet() ) {
      files.put( EMAIL + "messages/messages_" + m.getKey() + ".properties", emailProperties( m.getValue() )
        .getBytes( StandardCharsets.ISO_8859_1 ) );
    }
    files.put( "META-INF/keycloak-themes.json", ( "{\n  \"themes\": [\n    { \"name\": \"" + NAME
      + "\", \"types\": [\"login\", \"account\", \"email\"] }\n  ]\n}\n" ).getBytes( StandardCharsets.UTF_8 ) );
    return jar( files );
  }

  // ------------------------------------------------------------------ parts

  static String properties( String label, boolean dark ) {
    return "# " + label.replaceAll( "[^A-Za-z0-9 ().-]", "" ) + "\n"
      + "# Made by Helix from the brand pack (CWBA-1496). Install: docs/brand/keycloak-theme.md\n"
      + "parent=keycloak.v2\n"
      + "import=common/keycloak\n"
      + "styles=css/styles.css css/" + NAME + ".css\n"
      + "darkMode=" + dark + "\n";
  }

  /**
   * The account theme's properties (keycloak.v3 reads the logo, favicon and title from here). The title is the pack's
   * name as plain text: keycloak.v3's page escapes it.
   */
  static String accountProperties( String label, JsonNode b, boolean dark, boolean logo, boolean favicon ) {
    String name = b.path( "name" ).isTextual() ? b.path( "name" ).asText() : "Helix";
    StringBuilder p = new StringBuilder( "# " ).append( label.replaceAll( "[^A-Za-z0-9 ().-]", "" ) ).append( "\n" )
      .append( "# Made by Helix from the brand pack (CWBA-1512). Install: docs/brand/keycloak-theme.md\n" )
      .append( "parent=keycloak.v3\n" )
      .append( "styles=css/" ).append( NAME ).append( ".css\n" )
      .append( "darkMode=" ).append( dark ).append( "\n" )
      .append( "kcDarkModeClass=pf-v5-theme-dark\n" )
      .append( "title=" ).append( escape( name.replaceAll( "\\p{Cntrl}", " " ).trim() ) ).append( "\n" );
    if ( logo ) {
      p.append( "logo=/img/logo.png\n" );
    }
    if ( favicon ) {
      p.append( "favIcon=/img/favicon.ico\nfavIconType=image/x-icon\n" );
    }
    return p.toString();
  }

  static String emailThemeProperties( String label ) {
    return "# " + label.replaceAll( "[^A-Za-z0-9 ().-]", "" ) + "\n"
      + "# Made by Helix from the brand pack (CWBA-1513). Install: docs/brand/keycloak-theme.md\n"
      + "parent=keycloak\n";
  }

  /**
   * The e-mail words per Keycloak locale: the name, the e-mail footer and the legal footer, each the language's own
   * when the pack has one, else the pack's. A footer the pack doesn't have is left out (the layout then has no line
   * for it). Languages Keycloak has but the pack doesn't fall back to messages_en.
   */
  static Map<String, Map<String, String>> emailMessages( JsonNode b ) {
    Map<String, Map<String, String>> out = new LinkedHashMap<>();
    out.put( "en", emailWords( b, null ) );
    Iterator<Map.Entry<String, JsonNode>> it = b.path( "localized" ).fields();
    while ( it.hasNext() ) {
      Map.Entry<String, JsonNode> e = it.next();
      if ( e.getKey().matches( "[a-z]{2,3}(-[A-Z]{2})?" ) ) {
        out.put( e.getKey().replace( '-', '_' ), emailWords( b, e.getValue() ) );
      }
    }
    return out;
  }

  private static Map<String, String> emailWords( JsonNode b, JsonNode loc ) {
    Map<String, String> m = new LinkedHashMap<>();
    String name = b.path( "name" ).isTextual() ? b.path( "name" ).asText() : "Helix";
    m.put( "helixBrandName", pick( loc, "name", name ) );
    String footer = pick( loc, "emailFooter", b.path( "email" ).path( "footer" ).asText( null ) );
    if ( footer != null ) {
      m.put( "helixBrandEmailFooter", footer );
    }
    String legal = pick( loc, "legalFooter", b.path( "legal" ).path( "footer" ).asText( null ) );
    if ( legal != null ) {
      m.put( "helixBrandLegalFooter", legal );
    }
    return m;
  }

  private static String pick( JsonNode loc, String field, String fallback ) {
    JsonNode v = loc == null ? null : loc.path( field );
    String s = v != null && v.isTextual() ? v.asText() : fallback;
    s = s == null ? null : s.replaceAll( "\\p{Cntrl}", " " ).trim();
    return s == null || s.isEmpty() ? null : s;
  }

  /** messages_xx.properties for e-mails: plain text (the template's ${msg()} escapes it), quoted for MessageFormat. */
  static String emailProperties( Map<String, String> words ) {
    StringBuilder p = new StringBuilder( "# The brand's words for Keycloak's e-mails (CWBA-1513)\n" );
    words.forEach( ( k, v ) -> p.append( k ).append( '=' ).append( escape( format( v ) ) ).append( '\n' ) );
    return p.toString();
  }

  /**
   * The HTML e-mail layout, replacing keycloak's emailLayout macro. Tables and inline styles, as e-mail programs need.
   * Only checked values are written into it: colours #rrggbb, a font stack from the fixed list (double quotes made
   * single, as it sits in style attributes). The pack's words come in through ${msg(...)}, which Keycloak escapes.
   * The logo is a link to the theme's resources on Keycloak (url.resourcesUrl is absolute); mail programs that block
   * images show the name as the image's alt text.
   */
  static String emailTemplate( BrandTokens t, JsonNode sans, boolean logo, boolean footer, boolean legal ) {
    Map<String, String> c = t.derive( "light" );
    String bg = colour( c.get( "--hx-bg" ) );
    String surface = colour( c.get( "--hx-surface" ) );
    String fg = colour( c.get( "--hx-fg" ) );
    String muted = colour( c.get( "--hx-fg-muted" ) );
    String border = colour( c.get( "--hx-border" ) );
    String accent = colour( c.get( "--hx-accent" ) );
    String stack = sans.isTextual() && BrandCss.FONT_STACKS.containsKey( sans.asText() )
      ? BrandCss.FONT_STACKS.get( sans.asText() ).replace( '"', '\'' ) : EMAIL_FONTS;
    String font = "font-family:" + stack + ";";
    StringBuilder h = new StringBuilder();
    h.append( "<#macro emailLayout>\n" )
      .append( "<#-- Helix brand for Keycloak's HTML e-mails (CWBA-1513). Made by Helix from the brand pack. -->\n" )
      .append( "<html lang=\"${locale.language}\" dir=\"${(ltr)?then('ltr','rtl')}\">\n" )
      .append( "<head>\n<meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width, "
        + "initial-scale=1\">\n<meta name=\"color-scheme\" content=\"light\">\n" )
      .append( "<style>a { color: " ).append( accent ).append( "; }</style>\n</head>\n" )
      .append( "<body style=\"margin:0; padding:0; background-color:" ).append( bg ).append( ";\">\n" )
      .append( "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" "
        + "style=\"background-color:" ).append( bg ).append( ";\">\n" )
      .append( "<tr><td align=\"center\" style=\"padding:24px 12px;\">\n" )
      .append( "<table role=\"presentation\" width=\"600\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" "
        + "style=\"width:100%; max-width:600px; background-color:" ).append( surface ).append( "; border:1px solid " )
      .append( border ).append( "; border-top:4px solid " ).append( accent ).append( "; border-radius:8px;\">\n" )
      .append( "<tr><td style=\"padding:24px 32px 8px 32px; " ).append( font )
      .append( " font-size:20px; font-weight:600; color:" ).append( fg ).append( ";\">" );
    if ( logo ) {
      h.append( "<img src=\"${url.resourcesUrl}/img/logo.png\" alt=\"${msg(\"helixBrandName\")}\" height=\"40\" "
        + "style=\"display:block; height:40px; width:auto; border:0;\">" );
    } else {
      h.append( "${msg(\"helixBrandName\")}" );
    }
    h.append( "</td></tr>\n" )
      .append( "<tr><td style=\"padding:8px 32px 24px 32px; " ).append( font )
      .append( " font-size:15px; line-height:1.5; color:" ).append( fg ).append( ";\">\n<#nested>\n</td></tr>\n" );
    if ( footer || legal ) {
      h.append( "<tr><td style=\"padding:16px 32px 24px 32px; border-top:1px solid " ).append( border ).append( "; " )
        .append( font ).append( " font-size:12px; line-height:1.5; color:" ).append( muted ).append( ";\">" );
      if ( footer ) {
        h.append( "${msg(\"helixBrandEmailFooter\")}" );
      }
      if ( footer && legal ) {
        h.append( "<br>" );
      }
      if ( legal ) {
        h.append( "${msg(\"helixBrandLegalFooter\")}" );
      }
      h.append( "</td></tr>\n" );
    }
    h.append( "</table>\n</td></tr>\n</table>\n</body>\n</html>\n</#macro>\n" );
    return h.toString();
  }

  /** The product name per Keycloak locale: en (the pack's name) and each localized language that has a name. */
  static Map<String, String> names( JsonNode b ) {
    Map<String, String> out = new LinkedHashMap<>();
    String name = b.path( "name" ).isTextual() ? b.path( "name" ).asText() : "Helix";
    out.put( "en", name );
    Iterator<Map.Entry<String, JsonNode>> it = b.path( "localized" ).fields();
    while ( it.hasNext() ) {
      Map.Entry<String, JsonNode> e = it.next();
      String tag = e.getKey();
      if ( tag.matches( "[a-z]{2,3}(-[A-Z]{2})?" ) ) {
        JsonNode n = e.getValue().path( "name" );
        out.put( tag.replace( '-', '_' ), n.isTextual() ? n.asText() : name );
      }
    }
    return out;
  }

  /** messages_xx.properties: ASCII only (\\uXXXX), quoted for MessageFormat; loginTitleHtml HTML escaped. */
  static String messages( String name ) {
    String plain = name.replaceAll( "\\p{Cntrl}", " " ).trim();
    String html = plain.replace( "&", "&amp;" ).replace( "<", "&lt;" ).replace( ">", "&gt;" ).replace( "\"", "&quot;" )
      .replace( "'", "&#39;" );
    return "# The product name from the brand pack (CWBA-1496)\n"
      + "loginTitle=" + escape( format( plain ) ) + "\n"
      + "loginTitleHtml=" + escape( format( html ) ) + "\n";
  }

  /** Quotes ' { } for java.text.MessageFormat. */
  static String format( String s ) {
    return s.replace( "'", "''" ).replace( "{", "'{'" ).replace( "}", "'}'" );
  }

  /** A .properties value: ASCII, with \\uXXXX for everything else and the characters .properties treats specially. */
  static String escape( String s ) {
    StringBuilder out = new StringBuilder();
    for ( int i = 0; i < s.length(); i++ ) {
      char c = s.charAt( i );
      if ( c == '\\' ) {
        out.append( "\\\\" );
      } else if ( c < 0x20 || c > 0x7e || c == '=' || c == ':' || c == '#' || c == '!' || ( c == ' ' && i == 0 ) ) {
        out.append( String.format( Locale.ROOT, "\\u%04x", (int) c ) );
      } else {
        out.append( c );
      }
    }
    return out.toString();
  }

  /** What both themes share: fonts, the tokens (light, and dark when the pack has it) and the PatternFly controls. */
  static String common( BrandTokens t, boolean dark, JsonNode sans, List<String> fontFiles ) {
    StringBuilder css = new StringBuilder( "/* Helix brand for Keycloak (CWBA-1496, CWBA-1512). Values from the "
      + "brand pack's tokens. */\n" );
    String family = null;
    if ( sans.isObject() && !fontFiles.isEmpty() ) {
      family = BrandCss.family( sans );
      for ( String f : fontFiles ) {
        css.append( "@font-face { font-family: \"" ).append( family ).append( "\"; src: url(\"../fonts/" ).append( f )
          .append( "\") format(\"woff2\"); font-display: swap; }\n" );
      }
    }
    String stack = family != null ? "\"" + family + "\", system-ui, sans-serif"
      : sans.isTextual() ? BrandCss.fontStack( sans ) : null;
    css.append( ":root {\n" ).append( vars( t.derive( "light" ) ) );
    if ( stack != null ) {
      css.append( "  --pf-v5-global--FontFamily--text: " ).append( stack ).append( ";\n" );
      css.append( "  --pf-v5-global--FontFamily--heading: " ).append( stack ).append( ";\n" );
    }
    css.append( "}\n" );
    if ( dark ) {
      css.append( ".pf-v5-theme-dark {\n" ).append( vars( t.derive( "dark" ) ) ).append( "}\n" );
    }
    css.append( ".pf-v5-c-button.pf-m-primary { --pf-v5-c-button--m-primary--BackgroundColor: var(--hx-accent);"
      + " --pf-v5-c-button--m-primary--hover--BackgroundColor: var(--hx-accent-hover);"
      + " --pf-v5-c-button--m-primary--Color: var(--hx-accent-ink); --pf-v5-c-button--m-primary--hover--Color:"
      + " var(--hx-accent-ink); }\n"
      + ".pf-v5-c-form-control { --pf-v5-c-form-control--hover--after--BorderBottomColor: var(--hx-accent);"
      + " --pf-v5-c-form-control--focus--after--BorderBottomColor: var(--hx-accent); }\n"
      + ":focus-visible { outline: 2px solid var(--hx-focus); outline-offset: 2px; }\n" );
    if ( dark ) {
      // PatternFly's dark inputs and input buttons are a fixed grey; use the brand's page colour and border
      css.append( ".pf-v5-theme-dark .pf-v5-c-form-control { --pf-v5-c-form-control--BackgroundColor: var(--hx-bg);"
        + " --pf-v5-c-form-control--after--BorderBottomColor: var(--hx-border-strong); }\n"
        + ".pf-v5-theme-dark .pf-v5-c-button.pf-m-control { --pf-v5-c-button--m-control--BackgroundColor:"
        + " var(--hx-bg); --pf-v5-c-button--m-control--after--BorderBottomColor: var(--hx-border-strong); }\n" );
    }
    return css.toString();
  }

  /**
   * The sign-in page (keycloak.v2).
   *
   * @param wordmark the logo is a word mark (it carries the name: the text is hidden); else it is the square mark,
   *                 shown before the name
   */
  static String login( boolean logo, boolean logoDark, boolean wordmark ) {
    StringBuilder css = new StringBuilder( "html, .login-pf body { background: var(--hx-bg); color: var(--hx-fg); }\n"
      + ".pf-v5-c-login { background: none; }\n"
      + ".pf-v5-c-login__main { background: var(--hx-surface); border: 1px solid var(--hx-border);"
      + " border-radius: 12px; }\n"
      + "#kc-page-title, .pf-v5-c-form__label { color: var(--hx-fg); }\n" );
    // keycloak.v2 paints the header text white with !important (it expects its own dark page), so ours needs it too
    css.append( "#kc-header-wrapper { color: var(--hx-fg) !important; font-weight: 600; text-transform: none;"
      + " letter-spacing: normal; }\n" );
    if ( logo && wordmark ) {
      css.append( "#kc-header-wrapper { height: 48px; background: url(\"../img/logo.png\") center / contain no-repeat;"
        + " font-size: 0; color: transparent !important; }\n" );
      if ( logoDark ) {
        css.append( ".pf-v5-theme-dark #kc-header-wrapper { background-image: url(\"../img/logo-dark.png\"); }\n" );
      }
      css.append( "@media (forced-colors: active) { #kc-header-wrapper { background: none; font-size: 1.5rem;"
        + " color: CanvasText !important; height: auto; } }\n" );
    } else if ( logo ) {
      css.append( "#kc-header-wrapper { display: flex; align-items: center; justify-content: center; gap: 12px;"
        + " font-size: 1.5rem; }\n"
        + "#kc-header-wrapper::before { content: \"\"; flex: none; width: 48px; height: 48px;"
        + " background: url(\"../img/logo.png\") center / contain no-repeat; }\n" );
    }
    return css.toString();
  }

  /**
   * The account console (keycloak.v3): the top bar and the menu in the rail colour, as the Helix console's menu, the
   * page in the brand's background.
   */
  static String account() {
    return ".pf-v5-c-masthead { --pf-v5-c-masthead--BackgroundColor: var(--hx-rail-bg);"
      + " --pf-v5-c-masthead--c-toolbar--BackgroundColor: var(--hx-rail-bg); color: var(--hx-rail-fg-strong); }\n"
      + ".pf-v5-c-masthead .pf-v5-c-toolbar { --pf-v5-c-toolbar--BackgroundColor: var(--hx-rail-bg); }\n"
      + ".pf-v5-c-page__sidebar { --pf-v5-c-page__sidebar--BackgroundColor: var(--hx-rail-bg); }\n"
      + ".pf-v5-c-nav { --pf-v5-c-nav__link--Color: var(--hx-rail-fg); --pf-v5-c-nav__link--hover--Color:"
      + " var(--hx-rail-fg-strong); --pf-v5-c-nav__link--focus--Color: var(--hx-rail-fg-strong);"
      + " --pf-v5-c-nav__link--active--Color: var(--hx-rail-fg-strong); --pf-v5-c-nav__link--m-current--Color:"
      + " var(--hx-rail-fg-strong); --pf-v5-c-nav__link--hover--BackgroundColor: var(--hx-rail-divider);"
      + " --pf-v5-c-nav__link--m-current--BackgroundColor: var(--hx-rail-divider);"
      + " --pf-v5-c-nav__link--m-current--after--BorderColor: var(--hx-rail-active-bg);"
      + " --pf-v5-c-nav__link--active--after--BorderColor: var(--hx-rail-active-bg);"
      + " --pf-v5-c-nav__link--hover--after--BorderColor: var(--hx-rail-active-bg);"
      + " --pf-v5-c-nav--c-divider--BackgroundColor: var(--hx-rail-divider); }\n"
      + ".pf-v5-c-page__main-section { --pf-v5-c-page__main-section--BackgroundColor: var(--hx-bg);"
      + " --pf-v5-c-page__main-section--m-light--BackgroundColor: var(--hx-surface); }\n";
  }

  private static String vars( Map<String, String> tokens ) {
    Map<String, String> pf = new LinkedHashMap<>();
    pf.put( "--pf-v5-global--primary-color--100", "--hx-accent" );
    pf.put( "--pf-v5-global--primary-color--200", "--hx-accent-hover" );
    pf.put( "--pf-v5-global--link--Color", "--hx-accent" );
    pf.put( "--pf-v5-global--link--Color--hover", "--hx-accent-hover" );
    pf.put( "--pf-v5-global--Color--100", "--hx-fg" );
    pf.put( "--pf-v5-global--Color--200", "--hx-fg-muted" );
    pf.put( "--pf-v5-global--BackgroundColor--100", "--hx-surface" );
    pf.put( "--pf-v5-global--BorderColor--100", "--hx-border" );
    pf.put( "--keycloak-card-top-color", "--hx-accent" );
    StringBuilder out = new StringBuilder();
    for ( String hx : List.of( "--hx-bg", "--hx-surface", "--hx-fg", "--hx-fg-muted", "--hx-border",
      "--hx-border-strong", "--hx-rail-bg", "--hx-rail-fg", "--hx-rail-fg-strong", "--hx-rail-divider",
      "--hx-rail-active-bg", "--hx-accent",
      "--hx-accent-hover", "--hx-accent-ink", "--hx-focus" ) ) {
      out.append( "  " ).append( hx ).append( ": " ).append( colour( tokens.get( hx ) ) ).append( ";\n" );
    }
    pf.forEach( ( k, v ) -> out.append( "  " ).append( k ).append( ": var(" ).append( v ).append( ");\n" ) );
    return out.toString();
  }

  private static String colour( String v ) {
    if ( v == null || !v.matches( "#[0-9a-f]{6}" ) ) {
      throw new IllegalStateException( "not a colour: " + v );
    }
    return v;
  }

  private static String first( JsonNode b, String... slots ) {
    for ( String s : slots ) {
      JsonNode p = b.path( "logos" ).path( s );
      if ( p.isTextual() ) {
        return p.asText();
      }
    }
    return null;
  }

  /** A logo as PNG: the stored file (the server stores images as PNG), an SVG drawn. Null when there is none. */
  static byte[] png( BrandPack pack, String path ) throws IOException {
    byte[] f = path == null ? null : pack.file( path );
    if ( f == null ) {
      return null;
    }
    String type = BrandPack.type( f );
    if ( "svg".equals( type ) ) {
      return BrandSvg.toPng( f, 512 );
    }
    return "png".equals( type ) ? f : null;
  }

  /** An .ico holding one PNG image (Windows Vista and later, and every browser, read PNG inside ICO). */
  static byte[] ico( byte[] png ) {
    int w = be32( png, 16 );
    int h = be32( png, 20 );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    le( out, 0, 2 );
    le( out, 1, 2 ); // icon
    le( out, 1, 2 ); // one image
    out.write( w >= 256 ? 0 : w );
    out.write( h >= 256 ? 0 : h );
    out.write( 0 ); // no palette
    out.write( 0 );
    le( out, 1, 2 ); // planes
    le( out, 32, 2 ); // bits per pixel
    le( out, png.length, 4 );
    le( out, 22, 4 ); // offset of the image
    out.write( png, 0, png.length );
    return out.toByteArray();
  }

  private static int be32( byte[] b, int o ) {
    return ( ( b[ o ] & 0xff ) << 24 ) | ( ( b[ o + 1 ] & 0xff ) << 16 ) | ( ( b[ o + 2 ] & 0xff ) << 8 )
      | ( b[ o + 3 ] & 0xff );
  }

  private static void le( ByteArrayOutputStream out, int v, int n ) {
    for ( int i = 0; i < n; i++ ) {
      out.write( ( v >> ( 8 * i ) ) & 0xff );
    }
  }

  private static byte[] jar( Map<String, byte[]> files ) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipOutputStream z = new ZipOutputStream( out ) ) {
      for ( Map.Entry<String, byte[]> f : files.entrySet() ) {
        ZipEntry e = new ZipEntry( f.getKey() );
        e.setTimeLocal( TIME );
        z.putNextEntry( e );
        z.write( f.getValue() );
        z.closeEntry();
      }
    }
    return out.toByteArray();
  }
}
