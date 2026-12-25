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



package org.pentaho.platform.web.http.filters;

import org.apache.commons.text.StringEscapeUtils;
import org.apache.commons.lang3.StringUtils;
import org.owasp.encoder.Encode;
import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.engine.IPentahoRequestContext;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.api.usersettings.IUserSettingService;
import org.pentaho.platform.engine.core.system.PentahoRequestContextHolder;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.repository2.ClientRepositoryPaths;
import org.pentaho.platform.repository2.unified.jcr.JcrRepositoryFileUtils;
import org.pentaho.platform.util.messages.LocaleHelper;
import org.pentaho.platform.web.http.api.resources.services.FileService;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * If the request is searching for a webcontext.js, it writes out the content of the webcontext.js
 */
public class PentahoWebContextFilter implements Filter {

  public static final String WEB_CONTEXT_JS = "webcontext.js";

  public static final String PARAM_SSO_ENABLED = "ssoEnabled";

  private static final String REQUIREJS_LOCATION = "content/common-ui/resources/web/require.js";
  private static final String REQUIREJS_CONFIG_LOCATION = "content/common-ui/resources/web/require-cfg.js";
  private static final String REQUIREJS_INIT_LOCATION = "js/require-init.js";

  /*
   * The paths 'pentaho/environment' gives as server.packages and server.services. They were the OSGi bridge
   * (/osgi/) and its CXF services (/osgi/cxf/); the server has no OSGi container any more, but common-ui's
   * environment API still exposes them, so they keep their values.
   */
  static final String LEGACY_PACKAGES_PATH = "osgi/";
  static final String LEGACY_SERVICES_PATH = LEGACY_PACKAGES_PATH + "cxf/";

  static final String USE_FULL_URL_PARAM = "useFullyQualifiedUrl";

  static final String FILTER_APPLIED = "__pentaho_web_context_filter_applied";
  static final String initialComment = "/** webcontext.js is created by a PentahoWebContextFilter. "
    + "This filter searches for an incoming URI having \"webcontext.js\" in it. If it finds that, "
    + "it write CONTEXT_PATH and FULL_QUALIFIED_URL and it values from the servlet request to this js **/ \n\n\n";
  static final byte[] initialCommentBytes = initialComment.getBytes();

  private static final String JS = ".js";
  private static final String CSS = ".css";
  private static final String CONTEXT = "context";
  private static final String APPLICATION = "application";
  private static final String GLOBAL = "global";
  private static final String REQUIRE_JS = "requirejs";
  private FileService fileService;

  private String ssoEnabled = null;

  // Changed to not do so much work for every request
  private static final ThreadLocal<byte[]> THREAD_LOCAL_REQUIRE_SCRIPT = new ThreadLocal<>();
  protected static ICacheManager cache = PentahoSystem.getCacheManager( null );

  @Override
  public void init( FilterConfig filterConfig ) throws ServletException {
    this.setSsoEnabled( filterConfig.getInitParameter( PARAM_SSO_ENABLED ) );
    fileService = new FileService();
  }

  @Override
  public void destroy() {
    // TODO Auto-generated method stub
  }

  protected void close( OutputStream out ) {
    try {
      out.close();
    } catch ( IOException e ) {
      // TODO Auto-generated catch block
      e.printStackTrace();
    }
  }

  @Override
  public void doFilter( ServletRequest request, ServletResponse response, FilterChain chain )
          throws IOException, ServletException {
    HttpServletRequest httpRequest = (HttpServletRequest) request;
    HttpServletResponse httpResponse = (HttpServletResponse) response;

    String requestStr = httpRequest.getRequestURI();
    boolean isWebContextJSRequest = requestStr != null && requestStr.endsWith( WEB_CONTEXT_JS );

    if ( isWebContextJSRequest && httpRequest.getAttribute( FILTER_APPLIED ) == null ) {
      httpRequest.setAttribute( FILTER_APPLIED, Boolean.TRUE );

      try {
        response.setContentType( "text/javascript" );
        OutputStream out = response.getOutputStream();
        HashMap<String, String> webContextVariables = getWebContextVariables( httpRequest );

        out.write( initialCommentBytes );

        printWebContextVar( out, webContextVariables, "CONTEXT_PATH" );

        printWebContextVar( out, webContextVariables, "FULL_QUALIFIED_URL" );

        printWebContextVar( out, webContextVariables, "SERVER_PROTOCOL" );

        printWebContextVar( out, webContextVariables, "PENTAHO_CONTEXT_NAME" );

        printWebContextVar( out, webContextVariables, "active_theme" );

        printWebContextVar( out, webContextVariables, "requireCfg", false, false );

        // This var will enable correct redirect in Session Expire Dialog for a SSO scenario
        if ( getSsoEnabled() != null ) {
          printWebContextVar( out, webContextVariables, "ssoEnabled", false, false );
        }

        // config for 'pentaho/environment' amd module
        printPentahoEnvironmentConfig( out, webContextVariables );

        // Let all plugins contribute to the RequireJS config
        printResourcesForContext( REQUIRE_JS, out, httpRequest, false );

        byte[] requireScriptBytes = THREAD_LOCAL_REQUIRE_SCRIPT.get();
        if ( requireScriptBytes == null ) {
          printDocumentWrite( out, REQUIREJS_LOCATION );
          printDocumentWrite( out, REQUIREJS_CONFIG_LOCATION );
        } else {
          out.write( requireScriptBytes );
        }

        printWebContextVar( out, webContextVariables, "SESSION_NAME" );

        // Compute the effective locale and set it in the global scope. Also provide it as a module if the RequireJs
        // system is available.
        printWebContextVar( out, webContextVariables, "SESSION_LOCALE" );
        printLocaleModule( out, webContextVariables );

        printWebContextVar( out, webContextVariables, "HOME_FOLDER" );

        printWebContextVar( out, webContextVariables, "DEFAULT_FOLDER" );

        printWebContextVar( out, webContextVariables, "RESERVED_CHARS" );

        printWebContextVar( out, webContextVariables, "RESERVED_CHARS_DISPLAY" );

        printWebContextVar( out, webContextVariables, "RESERVED_CHARS_REGEX_PATTERN", true, false );

        boolean noOsgiRequireConfig = "true".equals( request.getParameter( "noOsgiRequireConfig" ) );
        if ( !noOsgiRequireConfig && !"anonymousUser".equals( getSession().getName() ) ) {
          final String useFullyQualifiedUrlParameter = httpRequest.getParameter( USE_FULL_URL_PARAM );

          String requireInitSrc = REQUIREJS_INIT_LOCATION + "?requirejs=false" + ( useFullyQualifiedUrlParameter != null
                  ? "&" + USE_FULL_URL_PARAM + "=" + useFullyQualifiedUrlParameter
                  : "" );

          printDocumentWrite( out, requireInitSrc );
        }

        boolean requireJsOnly = "true".equals( request.getParameter( "requireJsOnly" ) );

        if ( !requireJsOnly ) {
          // print global resources defined in plugins
          printResourcesForContext( GLOBAL, out, httpRequest, false );

          // print out external-resources defined in plugins if a context has been passed in
          boolean cssOnly = "true".equals( request.getParameter( "cssOnly" ) );

          String contextName = getContextNameVar( httpRequest );
          if ( StringUtils.isNotEmpty( contextName ) ) {
            printResourcesForContext( contextName, out, httpRequest, cssOnly );
          }
        }

        // Any subclass can add more information to webcontext.js
        addCustomInfo( out );

        out.close();
        return;
      } finally {
        httpRequest.removeAttribute( FILTER_APPLIED );
      }
    } else {
      chain.doFilter( httpRequest, httpResponse );
      return;
    }
  }

  Integer getRequireWaitTime() {
    Integer waitTime = null;

    if ( cache != null ) {
      waitTime = (Integer) cache.getFromGlobalCache( PentahoSystem.WAIT_SECONDS );
    }

    if ( waitTime == null ) {
      try {
        waitTime = Integer.valueOf( PentahoSystem.getSystemSetting( PentahoSystem.WAIT_SECONDS, "30" ) );
      } catch ( NumberFormatException e ) {
        waitTime = 30;
      }
      if ( cache != null ) {
        cache.putInGlobalCache( PentahoSystem.WAIT_SECONDS, waitTime );
      }

    }

    return waitTime;
  }

  // region get Environment Variables
  private String getActiveThemeVar( HttpServletRequest request ) {
    IPentahoSession session = getSession();

    String activeTheme = (String) session.getAttribute( "pentaho-user-theme" );

    String ua = request.getHeader( "User-Agent" );
    // check if we're coming from a mobile device, if so, lock to system default (ruby)
    if ( StringUtils.isNotEmpty( ua ) && ua.matches( ".*(?i)(iPad|iPod|iPhone|Android).*" ) ) {
      activeTheme = PentahoSystem.getSystemSetting( "default-theme", "ruby" );
    }

    if ( activeTheme == null ) {
      IUserSettingService settingsService = getUserSettingsService();

      try {
        activeTheme = settingsService.getUserSetting( "pentaho-user-theme", null ).getSettingValue();
      } catch ( Exception ignored ) {
        // the user settings service is not valid in the agile-bi deployment of the server
      }

      if ( activeTheme == null ) {
        activeTheme = PentahoSystem.getSystemSetting( "default-theme", "ruby" );
      }
    }

    return activeTheme;

  }

  HashMap<String, String> getWebContextVariables( HttpServletRequest request ) throws IOException {
    HashMap<String, String> map = new HashMap<>();

    map.put( "requireCfg", getRequireCfgVar() );                             // Global JS variable
    map.put( "ssoEnabled", getSsoEnabled() );                                // Global JS variable

    map.put( "application", getApplicationVar( request ) );                  // Internal variable
    map.put( "PENTAHO_CONTEXT_NAME", getContextNameVar( request ) );         // Global JS environment variable
    map.put( "FULL_QUALIFIED_URL", getFullyQualifiedServerUrlVar( request ) ); // Global JS environment variable
    map.put( "CONTEXT_PATH", getContextPathVar( request ) );                 // Global JS environment variable
    map.put( "SERVER_PROTOCOL", getServerProtocolVar( request ) );           // Global JS environment variable

    map.put( "active_theme", getActiveThemeVar( request ) );                 // Global JS environment variable
    map.put( "SESSION_LOCALE", getLocaleVar( request ) );                    // Global JS environment variable
    map.put( "SESSION_NAME", getSessionNameVar() );                          // Global JS environment variable
    map.put( "HOME_FOLDER", getHomeFolderVar() );                            // Global JS environment variable
    map.put( "DEFAULT_FOLDER", getDefaultFolderVar() );                      // Global JS environment variable

    map.put( "RESERVED_CHARS", getReservedCharsVar() );                      // Global JS environment variable
    map.put( "RESERVED_CHARS_DISPLAY", getReservedCharsDisplayVar() );       // Global JS environment variable
    map.put( "RESERVED_CHARS_REGEX_PATTERN", getReservedRegexPatternVar() ); // Global JS environment variable


    return map;
  }

  private String getLocaleVar( HttpServletRequest request ) {
    return LocaleHelper.getLocale().toString();
  }

  private String getSessionNameVar() {
    if ( getSession() == null ) {
      return null;
    }

    return getSession().getName();
  }

  private String getHomeFolderVar() {
    if ( getSession() == null ) {
      return null;
    }

    String sessionName = getSession().getName();
    return ClientRepositoryPaths.getUserHomeFolderPath( sessionName );
  }

  private String getDefaultFolderVar() {
    IPentahoSession session = getSession();
    if ( getSession() == null ) {
      return null;
    }
    String sessionName = session.getName();
    String anonymousUser = PentahoSystem.getSystemSetting( "anonymous-authentication/anonymous-user",
        "anonymousUser" );
    if ( session.isAuthenticated() && !anonymousUser.equals( sessionName ) ) {
      String path = ClientRepositoryPaths.getUserHomeFolderPath( sessionName );
      return fileService.doGetDefaultLocation( path );
    } else {
      String hidePropertyValue = PentahoSystem.get( ISystemConfig.class )
          .getProperty( PentahoSystem.HIDE_USER_HOME_FOLDER_ON_CREATION_PROPERTY );
      Boolean hideUserHomeFolder = hidePropertyValue != null && "true".equals( hidePropertyValue.toLowerCase() );
      if ( hideUserHomeFolder ) {
        return  ClientRepositoryPaths.getPublicFolderPath();
      } else {
        return ClientRepositoryPaths.getUserHomeFolderPath( sessionName );
      }
    }
  }

  private String getReservedCharsVar() {
    StringBuilder sb = new StringBuilder();
    for ( char c : getRepositoryReservedChars() ) {
      sb.append( c );
    }

    return sb.toString();
  }

  private String getReservedCharsDisplayVar() {
    List<Character> reservedCharacters = JcrRepositoryFileUtils.getReservedChars();
    StringBuilder sb = new StringBuilder();
    for ( int i = 0; i < reservedCharacters.size(); i++ ) {
      if ( reservedCharacters.get( i ) >= 0x07 && reservedCharacters.get( i ) <= 0x0d ) {
        sb.append( StringEscapeUtils.escapeJava( "" + reservedCharacters.get( i ) ) );
      } else {
        sb.append( reservedCharacters.get( i ) );
      }

      if ( i + 1 < reservedCharacters.size() ) {
        sb.append( ", " );
      }
    }

    return sb.toString();
  }

  private String getReservedRegexPatternVar() {
    return "/" + makeReservedCharPattern() + "/";
  }

  private String getContextNameVar( HttpServletRequest request ) {
    return request.getParameter( CONTEXT );
  }

  private String getApplicationVar( HttpServletRequest request ) {
    return request.getParameter( APPLICATION );
  }

  /**
   * The server's address for the page, guaranteed to have a trailing slash: the address the page was opened at when it
   * is one of {@code alternative-fully-qualified-server-urls} (CWBA-942), otherwise {@code fully-qualified-server-url}.
   * Legacy pages build their requests on it and ask for CSRF tokens only for addresses that start with it; at an
   * alternative address, the main one is another origin, so every change they made was refused. Only a configured
   * address is ever returned: the request's Host header can choose among them, not add one.
   */
  private String getFullyQualifiedServerUrlVar( HttpServletRequest request ) {
    String main = withTrailingSlash( getApplicationContext().getFullyQualifiedServerURL() );
    String alternatives = getAlternativeServerUrls();
    if ( request == null || StringUtils.isBlank( alternatives ) ) {
      return main;
    }
    for ( String alternative : alternatives.split( "," ) ) {
      String candidate = withTrailingSlash( alternative.trim() );
      if ( candidate.length() > 1 && isAddressOf( candidate, request ) ) {
        return candidate;
      }
    }
    return main;
  }

  private static String withTrailingSlash( String url ) {
    return url.endsWith( "/" ) ? url : url + "/";
  }

  /** Whether the address (scheme, host, port and path) is the one the request came to. */
  private boolean isAddressOf( String address, HttpServletRequest request ) {
    try {
      java.net.URI uri = new java.net.URI( address );
      String scheme = request.getScheme();
      String host = request.getServerName();
      if ( uri.getScheme() == null || uri.getHost() == null || scheme == null || host == null ) {
        return false;
      }
      String contextPath = request.getContextPath();
      if ( contextPath == null ) {
        IPentahoRequestContext requestContext = getRequestContext();
        contextPath = requestContext == null ? null : requestContext.getContextPath();
      }
      if ( contextPath == null ) {
        return false;
      }
      String path = uri.getPath() == null || uri.getPath().isEmpty() ? "/" : withTrailingSlash( uri.getPath() );
      return uri.getScheme().equalsIgnoreCase( scheme )
        && uri.getHost().equalsIgnoreCase( host )
        && effectivePort( uri.getPort(), uri.getScheme() ) == effectivePort( request.getServerPort(), scheme )
        && path.equals( withTrailingSlash( contextPath ) );
    } catch ( java.net.URISyntaxException e ) {
      return false;
    }
  }

  private static int effectivePort( int port, String scheme ) {
    if ( port > 0 ) {
      return port;
    }
    return "https".equalsIgnoreCase( scheme ) ? 443 : 80;
  }

  private String getContextPathVar( HttpServletRequest request ) {
    // split out a fully qualified url, guaranteed to have a trailing slash
    IPentahoRequestContext requestContext = getRequestContext();
    String contextPath = requestContext.getContextPath();

    final boolean shouldUseFullyQualifiedUrl = shouldUseFullyQualifiedUrl( request );
    if ( shouldUseFullyQualifiedUrl ) {
      contextPath = getFullyQualifiedServerUrlVar( request );
    }

    return contextPath;
  }

  private String getServerProtocolVar( HttpServletRequest request ) {
    String fullyQualifiedServerURL = getFullyQualifiedServerUrlVar( request );
    if ( fullyQualifiedServerURL.startsWith( "http" ) ) {
      return fullyQualifiedServerURL.substring( 0, fullyQualifiedServerURL.indexOf( ":" ) );
    }

    return "http";
  }

  private String getRequireCfgVar() {
    // setup a RequireJS config object for plugins to extend
    StringBuilder requireCfg = new StringBuilder();

    requireCfg
            .append( "{" )
            .append( "\n  waitSeconds: " ).append( getRequireWaitTime() ).append( "," )
            .append( "\n  paths: {}," )
            .append( "\n  shim: {}," )
            .append( "\n  map: {\"*\": {}}," )
            .append( "\n  bundles: {}," )
            .append( "\n  config: {\"pentaho/modules\": {}}," )
            .append( "\n  packages: []" )
            .append( "\n}" );

    return requireCfg.toString();
  }
  // endregion

  // region Print Methods
  private void printResourcesForContext( String contextName, OutputStream out, HttpServletRequest request,
                                         boolean printCssOnly ) throws IOException {

    IPluginManager pluginManager = getPluginManager();

    String reqStr = "";
    Map paramMap = request.getParameterMap();

    // Fix for BISERVER-7613, BISERVER-7614, BISERVER-7615
    // Make sure that parameters in the URL are encoded for Javascript safety since they'll be
    // added to Javascript fragments that get executed.
    if ( paramMap.size() > 0 ) {
      StringBuilder sb = new StringBuilder();
      Map.Entry<String, String[]> me;
      char sep = '?'; // first separator is '?'

      Iterator<Map.Entry<String, String[]>> it = paramMap.entrySet().iterator();
      int i;
      while ( it.hasNext() ) {
        me = it.next();
        for ( i = 0; i < me.getValue().length; i++ ) {
          sb.append( sep ).append( Encode.forJavaScript( me.getKey() ) ).append( "=" ).append(
              Encode.forJavaScript( me.getValue()[i] ) );
        }
        if ( sep == '?' ) {
          sep = '&'; // change the separator
        }
      }
      reqStr = sb.toString(); // get the request string.
    }

    List<String> externalResources = pluginManager.getExternalResourcesForContext( contextName );
    out.write( ( "\n<!-- Injecting web resources defined in by plugins as external-resources for: "
      + Encode.forHtml( contextName ) + "-->" ).getBytes() );

    if ( externalResources != null ) {
      for ( String res : externalResources ) {
        if ( res == null ) {
          continue;
        }

        if ( res.endsWith( JS ) && !printCssOnly ) {
          out.write( ( "\ndocument.write(\"<script language='javascript' type='text/javascript' src='\" + CONTEXT_PATH + \"" + res.trim() + reqStr + "'></scr\"+\"ipt>\");" //$NON-NLS-1$ //$NON-NLS-2$
          ).getBytes() );
        } else if ( res.endsWith( CSS ) ) {
          out.write( ( "\ndocument.write(\"<link rel='stylesheet' type='text/css' href='\" + CONTEXT_PATH + \"" + res.trim() + reqStr + "'/>\");" //$NON-NLS-1$ //$NON-NLS-2$
          ).getBytes() );
        }
      }
    }

  }

  private void printWebContextVar( OutputStream out, HashMap<String, String> webContextVariables,
                                   String variable ) throws IOException {
    printWebContextVar( out, webContextVariables, variable, true, true );
  }

  private void printWebContextVar( OutputStream out, HashMap<String, String> webContextVariables,
                                   String variable, boolean deprecated, boolean escapeValue ) throws IOException {
    String value = webContextVariables.get( variable );
    if ( escapeValue ) {
      value = escapeEnvironmentVar( value );
    }

    String deprecatedComment = deprecated
            ? "\n/** @deprecated - use 'pentaho/environment' module's variable instead */"
            : "";

    StringBuilder environmentVariable =
            new StringBuilder( deprecatedComment );
    environmentVariable.append( "\nvar " ).append( variable ).append( " = " ).append( value ).append( ";\n" );

    out.write( environmentVariable.toString().getBytes( "UTF-8" ) );
  }

  private void printLocaleModule( OutputStream out, HashMap<String, String> webContextVariables ) throws IOException {
    String value = escapeEnvironmentVar( webContextVariables.get( "SESSION_LOCALE" ) );

    StringBuilder localeModule = new StringBuilder( "// If RequireJs is available, supply a module" );

    localeModule
            .append( "\nif (typeof(pen) !== 'undefined' && pen.define) {" )
            .append( "\n  pen.define('Locale', {locale: " ).append( value ).append( " });" )
            .append( "\n}\n" );


    out.write( localeModule.toString().getBytes( "UTF-8" ) );
  }

  private void printPentahoEnvironmentConfig( OutputStream out, HashMap<String, String> webContextVariables )
          throws IOException {
    String application = escapeEnvironmentVar( webContextVariables.get( "application" ) );
    String theme = escapeEnvironmentVar( webContextVariables.get( "active_theme" ) );
    String locale = escapeEnvironmentVar( webContextVariables.get( "SESSION_LOCALE" ) );
    String userID = escapeEnvironmentVar( webContextVariables.get( "SESSION_NAME" ) );
    String userHome = escapeEnvironmentVar( webContextVariables.get( "HOME_FOLDER" ) );
    String reservedChars = escapeEnvironmentVar( webContextVariables.get( "RESERVED_CHARS" ) );
    String serverRoot = escapeEnvironmentVar( getServerRoot( webContextVariables ) );
    String serverPackages = escapeEnvironmentVar( getServerPackages( webContextVariables ) );

    String serverServices = escapeEnvironmentVar( getServerServices( webContextVariables ) );

    StringBuilder environmentModule = new StringBuilder( "\n// configuration for 'pentaho/environment' amd module" );
    environmentModule
            .append( "\nrequireCfg.config[\"pentaho/environment\"] = {" )
            .append( "\n  application: " ).append( application ).append( "," )
            .append( "\n  theme: " ).append( theme ).append( "," )
            .append( "\n  locale: " ).append( locale ).append( "," )

            .append( "\n  user: {" )
            .append( "\n    id: " ).append( userID ).append( "," )
            .append( "\n    home: " ).append( userHome )
            .append( "\n  }," )

            .append( "\n  reservedChars: " ).append( reservedChars ).append( "," )

            .append( "\n  server: {" )
            .append( "\n    root: " ).append( serverRoot ).append( "," )
            .append( "\n    packages: " ).append( serverPackages ).append( "," )
            .append( "\n    services: " ).append( serverServices )
            .append( "\n  }" )

            .append( "\n};\n" );

    out.write( environmentModule.toString().getBytes( "UTF-8" ) );
  }

  private void printDocumentWrite( OutputStream out, String location ) throws IOException {
    String script = "\ndocument.write(\"<script type='text/javascript' "
            + "src='\" + CONTEXT_PATH + \"" + location + "'></scr\"+\"ipt>\");\n";

    out.write( script.getBytes( "UTF-8" ) );
  }
  // endregion

  private String escapeEnvironmentVar( String value ) {
    if ( value != null ) {
      value = "\"" + StringEscapeUtils.escapeEcmaScript( value ) + "\"";
    }

    return value;
  }

  String getServerRoot( HashMap<String, String> webContextVariables ) {
    String root = webContextVariables.get( "CONTEXT_PATH" );

    if ( root != null && !root.isEmpty() ) {
      return root;
    }

    root = webContextVariables.get( "SERVER_PROTOCOL" );
    if ( root != null && !root.isEmpty() ) {
      return root;
    }

    return null;
  }

  String getServerPackages( HashMap<String, String> webContextVariables ) {
    return getServerRoot( webContextVariables ) + LEGACY_PACKAGES_PATH;
  }

  String getServerServices( HashMap<String, String> webContextVariables ) {
    return getServerRoot( webContextVariables ) + LEGACY_SERVICES_PATH;
  }

  private boolean shouldUseFullyQualifiedUrl( HttpServletRequest httpRequest ) {
    final String useFullyQualifiedUrlParameter = httpRequest.getParameter( USE_FULL_URL_PARAM );

    return "true".equals( useFullyQualifiedUrlParameter );
  }

  private static String makeReservedCharPattern() {
    // escape all reserved characters as they may have special meaning to regex engine
    StringBuilder buf = new StringBuilder();
    buf.append( ".*[" );
    for ( Character ch : JcrRepositoryFileUtils.getReservedChars() ) {
      buf.append( StringEscapeUtils.escapeEcmaScript( ch.toString() ) );
    }
    buf.append( "]+.*" );
    return buf.toString();
  }

  protected void addCustomInfo( OutputStream out ) throws IOException {
  }

  // region package-private methods for unit testing mock/spying
  List<Character> getRepositoryReservedChars() {
    return JcrRepositoryFileUtils.getReservedChars();
  }

  IApplicationContext getApplicationContext() {
    return PentahoSystem.getApplicationContext();
  }

  /** {@code alternative-fully-qualified-server-urls} from server.properties; null when not set. */
  String getAlternativeServerUrls() {
    ISystemConfig config = PentahoSystem.get( ISystemConfig.class );
    return config == null ? null : config.getProperty( "server.alternative-fully-qualified-server-urls" );
  }

  IPentahoRequestContext getRequestContext() {
    return PentahoRequestContextHolder.getRequestContext();
  }

  IPentahoSession getSession() {
    return PentahoSessionHolder.getSession();
  }

  IPluginManager getPluginManager() {
    return PentahoSystem.get( IPluginManager.class );
  }

  IUserSettingService getUserSettingsService() {
    return PentahoSystem.get( IUserSettingService.class, getSession() );
  }

  /**
   * The ssoEnabled init parameter, or [helix] "true" when it is not set and a sign-in plugin (e.g. the Helix SSO
   * plugin) publishes a sign-in method.
   */
  public String getSsoEnabled() {
    if ( ssoEnabled == null && org.pentaho.platform.web.http.security.AuthenticationMethod.ssoAvailable() ) {
      return "true";
    }
    return ssoEnabled;
  }

  public void setSsoEnabled( String ssoEnabled ) {
    this.ssoEnabled = ssoEnabled;
  }
  // endregion
}
