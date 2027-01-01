<%--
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
* Copyright (c) 2002-2023 Pentaho.  All rights reserved.
--%>

<%@ taglib prefix='c' uri='http://java.sun.com/jstl/core'%>
<%@
    page language="java"
    import="org.springframework.security.web.savedrequest.SavedRequest,
            com.crosswalkdata.platform.i18n.HelixLanguages,
            com.crosswalkdata.helix.brand.SignInBrand,
            org.pentaho.platform.web.http.security.PreventBruteForceException,
            java.time.Instant,
            java.time.ZoneId,
            java.time.format.DateTimeFormatter,
            java.time.format.FormatStyle,
            org.pentaho.platform.engine.core.system.PentahoSystem,
            org.pentaho.platform.util.messages.LocaleHelper,
            org.pentaho.platform.api.engine.IPentahoSession,
            org.pentaho.platform.api.engine.IPluginManager,
            org.pentaho.platform.web.jsp.messages.Messages,
            org.pentaho.platform.web.http.security.AuthenticationMethod,
            java.util.ArrayList,
            java.util.Iterator,
            java.util.LinkedHashMap,
            java.util.List,
            java.util.Locale,
            java.util.Map,
            java.util.StringTokenizer,
            jakarta.servlet.http.HttpSession,
            org.pentaho.platform.engine.core.system.PentahoSessionHolder,
            org.owasp.encoder.Encode"%>
<%!
  // List of request URL strings to look for to send 401

  private List<String> send401RequestList;

  public final String SPRING_SECURITY_SAVED_REQUEST_KEY = "SPRING_SECURITY_SAVED_REQUEST";
  public final String SPRING_SECURITY_LAST_EXCEPTION_KEY = "SPRING_SECURITY_LAST_EXCEPTION";

  public void jspInit() {
    // super.jspInit();
    send401RequestList = new ArrayList<String>();
    String unauthList = getServletConfig().getInitParameter("send401List"); //$NON-NLS-1$
    if (unauthList == null) {
      send401RequestList.add("AdhocWebService"); //$NON-NLS-1$
    } else {
      StringTokenizer st = new StringTokenizer(unauthList, ","); //$NON-NLS-1$
      String requestStr;
      while (st.hasMoreElements()) {
        requestStr = st.nextToken();
        send401RequestList.add(requestStr.trim());
      }
    }
  }
%>
<%
  response.setCharacterEncoding(LocaleHelper.getSystemEncoding());
  String path = request.getContextPath();

  IPentahoSession userSession = PentahoSessionHolder.getSession();
  // SPRING_SECURITY_SAVED_REQUEST_KEY contains the URL the user originally wanted before being redirected to the login page
  // if the requested url is in the list of URLs specified in the web.xml's init-param send401List,
  // then return a 401 status now and don't show a login page (401 means not authenticated)
  Object reqObj = request.getSession().getAttribute(SPRING_SECURITY_SAVED_REQUEST_KEY);
  String requestedURL = "";
  if (reqObj != null) {
    requestedURL = ((SavedRequest) reqObj).getRedirectUrl();

    String lookFor;
    for (int i=0; i<send401RequestList.size(); i++) {
      lookFor = send401RequestList.get(i);
      if ( requestedURL.indexOf(lookFor) >=0 ) {
        response.sendError(401);
        return;
      }
    }
  }

  boolean loggedIn = request.getRemoteUser() != null && request.getRemoteUser() != "";
  int year = (new java.util.Date()).getYear() + 1900;


  // [helix] Sign-in methods published by a sign-in plugin (e.g. Helix SSO): one button each.
  List<AuthenticationMethod> ssoMethods = loggedIn ? new ArrayList<AuthenticationMethod>() : AuthenticationMethod.published();
  // ?local=1 always shows the password form (the break-glass path) and never redirects.
  boolean localForm = "1".equals(request.getParameter("local"));
  String ssoError = request.getParameter("sso_error");
  if (ssoError != null && !"unavailable".equals(ssoError) && !"refused".equals(ssoError)
      && !"company_account".equals(ssoError) && !"no_role".equals(ssoError)) {
    ssoError = "refused";
  }
  // The identity provider named in an error: only a published method's own display name, never the raw parameter.
  String ssoErrorIdp = null;
  for (AuthenticationMethod m : ssoMethods) {
    if (m.getId().equals(request.getParameter("idp"))) {
      ssoErrorIdp = m.getDisplayName() != null ? m.getDisplayName() : m.getId();
    }
  }
  if (!loggedIn && !localForm && ssoError == null && request.getParameter("login_error") == null
      && ssoMethods.size() == 1 && Boolean.TRUE.equals(ssoMethods.get(0).getAutoRedirect())) {
    response.sendRedirect(path + "/" + ssoMethods.get(0).getUrl());
    return;
  }
%>
<%
  // [helix] Already signed in: go where the user was heading, or the Helix console's Home (CWBA-57).
  if (loggedIn) {
    response.sendRedirect(requestedURL != null && !requestedURL.isEmpty() ? requestedURL : path + "/console/home");
    return;
  }
%>
<%
  // [helix] CWBA-1457: the page's language is the one picked with its switch (kept for this browser), else the
  // browser's first language that Helix has, else English; the same list as the console (HelixLanguages).
  String pickedLang = request.getParameter(HelixLanguages.PARAM);
  String pageLang = HelixLanguages.signInLanguage(pickedLang, HelixLanguages.cookie(request), HelixLanguages.browserLocales(request));
  Locale pageLocale = HelixLanguages.toLocale(pageLang);
  LocaleHelper.setThreadLocaleOverride(pageLocale);
  if (HelixLanguages.languageOf(pickedLang) != null) {
    HelixLanguages.remember(request, response, pageLang);
  }
  // [helix] CWBA-1484: the published brand (public fields only), in the page's language; Helix's own when there is none
  // or it can't be read. Every value comes out escaped (SignInBrand).
  SignInBrand brand = SignInBrand.current(path, pageLang);
%>
<%!
  public boolean isUserBlocked(HttpSession session) {
    Object springLastException = session.getAttribute(SPRING_SECURITY_LAST_EXCEPTION_KEY);
    return springLastException != null && springLastException instanceof PreventBruteForceException;
  }
%>
<!DOCTYPE html>
<html lang="<%=Encode.forHtmlAttribute(pageLang)%>">
<head>
  <meta http-equiv="Content-Type" content="text/html; charset=utf-8" />
  <title><%=brand.product(Messages.getInstance().getString("UI.PUC.TITLE"))%></title>

  <%
    String ua = request.getHeader( "User-Agent" );
    if ( ua != null ) {
      ua = ua.toLowerCase();
    } else {
      ua = "none";
    }
    if ( !"desktop".equalsIgnoreCase( request.getParameter( "mode") ) ) {
      if ( ua.contains( "ipad" )   || ua.contains( "ipod" )    ||
           ua.contains( "iphone" ) || ua.contains( "android" ) ||
           "mobile".equalsIgnoreCase( request.getParameter( "mode" ) ) ) {

        IPluginManager pluginManager = PentahoSystem.get( IPluginManager.class, PentahoSessionHolder.getSession() );
        List<String> pluginIds = pluginManager.getRegisteredPlugins();
        for ( String id : pluginIds ) {
          String mobileRedirect = (String)pluginManager.getPluginSetting( id, "mobile-redirect", null );
          if ( mobileRedirect != null ) {
            // we have a mobile redirect
            String queryString = request.getQueryString();
            if( queryString != null ) {
              final Map<String, String> queryPairs = new LinkedHashMap<String, String>();
              //Check for deep linking by fetching the name and startup-url values from URL query parameters
              String[] pairs = queryString.split( "&" );
              for ( String pair : pairs ) {
                int delimiter = pair.indexOf( "=" );
                queryPairs.put( Encode.forJavaScript( pair.substring( 0, delimiter ) ),  Encode.forJavaScript( pair.substring( delimiter + 1 ) ) );
              }
              if ( queryPairs.size() > 0 ) {
                mobileRedirect += "?";
                Iterator it = queryPairs.entrySet().iterator();
                while ( it.hasNext() ) {
                  Map.Entry entry = (Map.Entry) it.next();
                  mobileRedirect += entry.getKey() + "=" + entry.getValue();
                  it.remove();
                    if ( it.hasNext() ){
                      mobileRedirect += "&";
                    }
                }
              }
            }
  %>
  <script type="text/javascript">
    if(typeof window.top.PentahoMobile != "undefined"){
      window.top.location.reload();
    } else {
      var tag = document.createElement('META');
      tag.setAttribute('HTTP-EQUIV', 'refresh');
      tag.setAttribute('CONTENT', '0;URL=<%=mobileRedirect%>');
      document.getElementsByTagName('HEAD')[0].appendChild(tag);
    }
  </script>
</head>
<BODY>
<!-- this div is here for authentication detection (used by mobile, PIR, etc) -->
<div style="display:none">j_spring_security_check</div>
</BODY>
</HTML>
<%
          return;
        }
      }
    }
  }
%>

<%
  // [helix] Sign-in page states, all decided here so the page works without JavaScript.
  boolean loginError = request.getParameter("login_error") != null;
  boolean blocked = loginError && isUserBlocked(session);
  // CWBA-948: when the lock ends comes from the refusal the server kept in this session, never from the link
  // (a plain Instant in the session, set with the refusal; only JDK types here, so the page compiles against any jar)
  Object lockAttr = blocked ? session.getAttribute("helix.signIn.lockedUntil") : null;
  Instant lockedUntil = lockAttr instanceof Instant && ((Instant) lockAttr).isAfter(Instant.now()) ? (Instant) lockAttr : null;
  boolean ssoOn = !ssoMethods.isEmpty();
  // With SSO the password form folds behind "Use a password instead"; it is open for ?local=1 and on errors.
  boolean formOpen = !ssoOn || localForm || loginError || ssoError != null;
  Messages msg = Messages.getInstance();
  String errorText = null;
  boolean errorIsWarning = false;
  if (lockedUntil != null) {
    String at = "<time id=\"locked-until\" datetime=\"" + Encode.forHtmlAttribute(lockedUntil.toString()) + "\">"
      + Encode.forHtml(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(pageLocale)
        .withZone(ZoneId.systemDefault()).format(lockedUntil)) + "</time>";
    long secondsLeft = Math.max(1, (lockedUntil.toEpochMilli() - System.currentTimeMillis() + 999) / 1000);
    errorText = msg.getString("UI.PUC.LOGIN.HELIX.LOCKED_UNTIL", at, String.valueOf((secondsLeft + 59) / 60));
    if (ssoOn) {
      errorText += " " + msg.getString("UI.PUC.LOGIN.HELIX.LOCKED_SSO");
    }
  } else if (blocked) {
    errorText = msg.getString("UI.PUC.LOGIN.HELIX.LOCKED");
  } else if (loginError) {
    errorText = msg.getString("UI.PUC.LOGIN.HELIX.BAD");
  } else if ("unavailable".equals(ssoError)) {
    errorIsWarning = true;
    errorText = ssoErrorIdp != null
      ? msg.getString("UI.PUC.LOGIN.SSO.UNAVAILABLE", Encode.forHtml(ssoErrorIdp))
      : msg.getString("UI.PUC.LOGIN.SSO.UNAVAILABLE_ANY");
  } else if ("company_account".equals(ssoError)) {
    errorText = msg.getString("UI.PUC.LOGIN.SSO.COMPANY_ACCOUNT");
  } else if ("no_role".equals(ssoError)) {
    // CWBA-1389: never the user's groups, only that none gives access
    errorText = brand.product(msg.getString("UI.PUC.LOGIN.SSO.NO_ROLE"));
  } else if ("refused".equals(ssoError)) {
    errorText = msg.getString("UI.PUC.LOGIN.SSO.REFUSED");
  }
%>
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light dark">
<link rel="icon" href="<%=brand.faviconUrl()%>"/>
<% if (brand.appleTouchUrl() != null) { %><link rel="apple-touch-icon" href="<%=brand.appleTouchUrl()%>"/><% } %>
<style>
  /* Helix sign-in (CWBA-335): the console's Atlas tokens, light and dark. Inline: the page is
     shown before sign-in, when static files outside it are not served. */
  :root{color-scheme:light dark;--bg:#ffffff;--surface:#ffffff;--ink:#1a1d3a;--soft:#3d415c;--muted:#5b6079;--line:#d2d7ea;--accent:#3451d1;--accent-hover:#2639a3;--accent-ink:#ffffff;--focus:#3451d1;--danger-bg:#fdeae3;--danger-fg:#a63a1b;--warn-bg:#fdf3d8;--warn-fg:#7a5300;--panel:#1c2150;--panel-ink:#ffffff;--panel-soft:#c3c9f2;--panel-line:#2e3466;--panel-mark:#8ea2ff}
  @media (prefers-color-scheme:dark){:root{--bg:#0f1230;--surface:#171b3d;--ink:#e6e8f7;--soft:#c9cde8;--muted:#a3a9cc;--line:#3a4072;--accent:#7c93ff;--accent-hover:#9aadff;--accent-ink:#0f1230;--focus:#9aadff;--danger-bg:#44201a;--danger-fg:#f3a58c;--warn-bg:#3d3115;--warn-fg:#f0c869;--panel:#0b0e26;--panel-line:#232850}}
  *{box-sizing:border-box}
  html,body{height:100%}
  body{margin:0;background:var(--bg);color:var(--ink);font:16px/1.5 "Plus Jakarta Sans",system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
  .page{display:grid;grid-template-columns:minmax(0,1.05fr) minmax(0,1fr);min-height:100%}
  .panel{position:relative;overflow:hidden;background:var(--panel);color:var(--panel-ink);padding:40px clamp(28px,4vw,56px);display:flex;flex-direction:column;justify-content:space-between;gap:32px}
  .panel svg.art{position:absolute;right:-80px;bottom:-60px;width:min(560px,80%);height:auto;pointer-events:none}
  .brand{position:relative;display:flex;align-items:center;gap:10px;font-weight:800;font-size:20px;color:inherit}
  .claim{position:relative;max-width:13ch;font-size:clamp(32px,3.4vw,44px);line-height:1.05;letter-spacing:-.02em;font-weight:800;margin:0}
  .claim small{display:block;margin-top:14px;max-width:32ch;font-size:16px;line-height:1.5;font-weight:500;letter-spacing:0;color:var(--panel-soft)}
  main{display:grid;place-items:center;padding:40px 24px}
  .signin{width:100%;max-width:400px}
  .signin .brand{display:none;color:var(--ink);margin-bottom:28px}
  h1{font-size:28px;line-height:1.15;letter-spacing:-.01em;font-weight:800;margin:0 0 6px}
  .sub{color:var(--muted);margin:0 0 24px;font-size:15px}
  .alert{display:flex;gap:10px;align-items:flex-start;border-radius:10px;padding:12px 14px;margin:0 0 20px;background:var(--danger-bg);color:var(--danger-fg);font-size:15px}
  .alert.warn{background:var(--warn-bg);color:var(--warn-fg)}
  .alert.ok{background:var(--surface);border:1px solid var(--line);color:var(--soft)}
  .alert[hidden]{display:none}
  .alert svg{flex:none;margin-top:2px}
  .btn{display:flex;align-items:center;justify-content:center;gap:10px;width:100%;min-height:48px;padding:0 16px;border-radius:10px;border:1px solid var(--line);background:var(--surface);color:var(--ink);font-family:inherit;font-size:16px;font-weight:700;line-height:1.2;text-decoration:none;cursor:pointer}
  .btn.primary{background:var(--accent);border-color:var(--accent);color:var(--accent-ink)}
  .btn.primary:hover{background:var(--accent-hover);border-color:var(--accent-hover)}
  .btn+.btn{margin-top:10px}
  .btn:focus-visible,input:focus-visible,summary:focus-visible,a:focus-visible{outline:3px solid var(--focus);outline-offset:2px}
  details{margin-top:16px}
  summary{list-style:none;cursor:pointer;display:inline-flex;align-items:center;min-height:44px;color:var(--accent);font-weight:600;text-decoration:underline;text-underline-offset:3px}
  summary::-webkit-details-marker{display:none}
  details[open] summary{display:none}
  .or{display:flex;align-items:center;gap:12px;color:var(--muted);font-size:14px;margin:22px 0 6px}
  .or::before,.or::after{content:"";flex:1;height:1px;background:var(--line)}
  label{display:block;font-size:14px;font-weight:600;color:var(--soft);margin:14px 0 6px}
  input[type=text],input[type=password]{width:100%;height:48px;border-radius:10px;border:1px solid var(--line);background:var(--surface);color:var(--ink);padding:0 14px;font-family:inherit;font-size:16px}
  input[aria-invalid=true]{border-color:var(--danger-fg)}
  form .btn{margin-top:22px}
  .local{display:inline-flex;font-size:13px;font-weight:700;border-radius:999px;padding:3px 10px;margin-bottom:12px;background:var(--warn-bg);color:var(--warn-fg)}
  .back{display:inline-flex;align-items:center;min-height:44px;margin-top:8px;color:var(--accent);font-weight:600}
  footer{color:var(--muted);font-size:13px;margin-top:28px}
  .lang{display:flex;align-items:center;gap:8px;margin-top:16px;color:var(--muted);font-size:13px}
  .lang select{min-height:36px;border-radius:8px;border:1px solid var(--line);background:var(--surface);color:var(--ink);padding:0 8px;font-family:inherit;font-size:13px}
  .lang button{min-height:36px;border-radius:8px;border:1px solid var(--line);background:var(--surface);color:var(--ink);padding:0 10px;font-family:inherit;font-size:13px;cursor:pointer}
  .lang select:focus-visible,.lang button:focus-visible{outline:3px solid var(--focus);outline-offset:2px}
  @media (max-width:820px){.page{grid-template-columns:minmax(0,1fr)}.panel{display:none}.signin .brand{display:flex}main{place-items:start center;padding-top:48px}}
  .notice{color:var(--muted);font-size:13px;margin-top:12px}
  <%-- CWBA-1484: the brand's colours (worked out by the token rules, never free text), font and panel image --%>
  <%= brand.style() %>
</style>
</head>
<body>
<div class="page">
  <section class="panel" aria-hidden="true">
    <div class="brand">
      <% if (brand.markUrl() != null) { %><img src="<%=brand.markUrl()%>" alt=""><% } else if (brand.isDefault()) { %>
      <svg width="30" height="30" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M7 2c0 5 10 5 10 10s-10 5-10 10"/><path d="M17 2c0 5-10 5-10 10s10 5 10 10" stroke="#8ea2ff"/><path d="M9.5 5h5M9.5 19h5"/></svg>
      <% } %>
      <%=brand.name()%>
    </div>
    <p class="claim"><%=brand.claim(msg.getString("UI.PUC.LOGIN.HELIX.CLAIM"))%><small><%=brand.subClaim(msg.getString("UI.PUC.LOGIN.HELIX.CLAIM_SUB"))%></small></p>
    <svg class="art" viewBox="0 0 420 420">
      <rect x="60" y="40" width="300" height="22" rx="11" fill="#2e3466"/><rect x="140" y="80" width="220" height="22" rx="11" fill="#3451d1" opacity=".85"/>
      <rect x="100" y="120" width="260" height="22" rx="11" fill="#2e3466"/><rect x="180" y="160" width="180" height="22" rx="11" fill="#2e3466" opacity=".8"/>
      <rect x="80" y="200" width="280" height="22" rx="11" fill="#3451d1" opacity=".7"/><rect x="160" y="240" width="200" height="22" rx="11" fill="#2e3466"/>
      <rect x="120" y="280" width="240" height="22" rx="11" fill="#2e3466" opacity=".8"/><rect x="200" y="320" width="160" height="22" rx="11" fill="#3451d1" opacity=".85"/>
      <path d="M150 0c0 105 210 105 210 210s-210 105-210 210" fill="none" stroke="#8ea2ff" stroke-width="16" stroke-linecap="round" opacity=".55"/>
      <path d="M360 0c0 105-210 105-210 210s210 105 210 210" fill="none" stroke="#3451d1" stroke-width="16" stroke-linecap="round"/>
    </svg>
  </section>

  <main>
    <div class="signin">
      <div class="brand">
        <% if (brand.markUrl() != null) { %><img src="<%=brand.markUrl()%>" alt=""><% } else if (brand.isDefault()) { %>
        <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M7 2c0 5 10 5 10 10s-10 5-10 10"/><path d="M17 2c0 5-10 5-10 10s10 5 10 10" stroke="#8ea2ff"/><path d="M9.5 5h5M9.5 19h5"/></svg>
        <% } %>
        <%=brand.name()%>
      </div>
      <% if (localForm && ssoOn) { %><span class="local">?local=1</span><% } %>
      <h1><%= localForm && ssoOn ? msg.getString("UI.PUC.LOGIN.HELIX.LOCAL_TITLE") : brand.product(msg.getString("UI.PUC.LOGIN.HELIX.TITLE")) %></h1>
      <p class="sub"><%= localForm && ssoOn ? msg.getString("UI.PUC.LOGIN.HELIX.LOCAL_SUB") : msg.getString("UI.PUC.LOGIN.HELIX.SUB") %></p>

      <%-- After Sign out (CWBA-785, A4): the console leaves a mark in this tab's session storage; the script shows this. --%>
      <% if (errorText == null) {
           String signedOutText = msg.getString("UI.PUC.LOGIN.HELIX.SIGNED_OUT");
           if (signedOutText == null || signedOutText.startsWith("!")) signedOutText = "You have signed out.";
      %>
      <div id="signed-out" class="alert ok" role="status" hidden>
        <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="m8 12 3 3 5-6"/></svg>
        <div><%= signedOutText %></div>
      </div>
      <% } %>
      <% if (errorText != null) { %>
      <div id="login-error" class="alert<%= errorIsWarning ? " warn" : "" %>" role="alert">
        <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 7v6M12 17h.01"/></svg>
        <div><%= errorText %></div>
      </div>
      <% } %>

      <% if (ssoOn && !localForm) {
           for (AuthenticationMethod m : ssoMethods) {
             String label = m.getDisplayName() != null ? m.getDisplayName() : m.getId(); %>
      <a class="btn primary sso-method" id="sso-<%=Encode.forHtmlAttribute(m.getId())%>"
         href="<%=Encode.forHtmlAttribute(path + "/" + m.getUrl())%>"><%=msg.getString("UI.PUC.LOGIN.SSO.SIGN_IN_WITH", Encode.forHtml(label))%></a>
      <%   }
         } %>

      <% if (ssoOn && !localForm) { %>
      <details<%= formOpen ? " open" : "" %>>
        <summary><%=msg.getString("UI.PUC.LOGIN.HELIX.USE_PASSWORD")%></summary>
        <div class="or"><%=msg.getString("UI.PUC.LOGIN.HELIX.OR")%></div>
      <% } %>
        <form name="login" id="login" action="j_spring_security_check" method="POST">
          <label for="j_username"><%=msg.getString("UI.PUC.LOGIN.HELIX.USERNAME")%></label>
          <input id="j_username" name="j_username" type="text" autocomplete="username" autocapitalize="none" spellcheck="false" required
                 <%= errorText != null ? "aria-describedby=\"login-error\"" : "" %>
                 <%= formOpen && (!ssoOn || localForm) && !loginError ? "autofocus" : "" %>>
          <label for="j_password"><%=msg.getString("UI.PUC.LOGIN.HELIX.PASSWORD")%></label>
          <input id="j_password" name="j_password" type="password" autocomplete="current-password" required
                 <%= errorText != null ? "aria-describedby=\"login-error\"" : "" %> <%= loginError ? "aria-invalid=\"true\" autofocus" : "" %>>
          <button type="submit" id="loginbtn" class="btn<%= ssoOn && !localForm ? "" : " primary" %>"><%=msg.getString("UI.PUC.LOGIN.HELIX.SIGN_IN")%></button>
        </form>
      <% if (ssoOn && !localForm) { %>
      </details>
      <% } %>

      <% if (localForm && ssoOn) { %>
      <a class="back" href="<%=Encode.forHtmlAttribute(path + "/Login")%>"><%=msg.getString("UI.PUC.LOGIN.HELIX.BACK")%></a>
      <% } %>

      <footer><%=msg.getString("UI.PUC.LOGIN.HELIX.FOOTER")%></footer>
      <% if (brand.notice() != null) { %><p class="notice"><%=brand.notice()%></p><% } %>

      <%-- CWBA-1457: the language switch; the page reloads in the language picked and keeps it for this browser. --%>
      <form class="lang" id="language" method="get" action="<%=Encode.forHtmlAttribute(path + "/Login")%>">
        <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c2.5 2.7 3.8 5.7 3.8 9s-1.3 6.3-3.8 9c-2.5-2.7-3.8-5.7-3.8-9S9.5 5.7 12 3z"/></svg>
        <label for="lang"><%=msg.getString("UI.PUC.LOGIN.HELIX.LANGUAGE")%></label>
        <select id="lang" name="<%=HelixLanguages.PARAM%>">
          <% for (HelixLanguages.Language l : HelixLanguages.list()) { %>
          <option value="<%=Encode.forHtmlAttribute(l.code())%>" lang="<%=Encode.forHtmlAttribute(l.code())%>"<%= l.code().equals(pageLang) ? " selected" : "" %>><%=Encode.forHtml(l.name())%></option>
          <% } %>
        </select>
        <% if (localForm) { %><input type="hidden" name="local" value="1"><% } %>
        <% if (ssoError != null) { %><input type="hidden" name="sso_error" value="<%=Encode.forHtmlAttribute(ssoError)%>"><% } %>
        <% if (ssoErrorIdp != null) { %><input type="hidden" name="idp" value="<%=Encode.forHtmlAttribute(request.getParameter("idp"))%>"><% } %>
        <button type="submit" id="lang-apply"><%=msg.getString("UI.PUC.LOGIN.HELIX.LANGUAGE_APPLY")%></button>
      </form>
    </div>
  </main>
</div>
<script>
  // Trim the user name before it is sent, as the old page did. Everything else works without script.
  // CWBA-784: after a wrong password the page comes back empty, so the user name is kept in this tab's
  // sessionStorage (never the password) and put back; the cursor goes to the password, the only field to retype.
  // CWBA-948: the lock's end in the browser's own time zone (the server wrote it in its own)
  // CWBA-1457: picking a language applies it at once; without script the Change button does
  (function () {
    var form = document.getElementById('language');
    var apply = document.getElementById('lang-apply');
    if (!form || !apply) return;
    apply.hidden = true;
    document.getElementById('lang').addEventListener('change', function () { form.submit(); });
  })();
  (function () {
    var t = document.getElementById('locked-until');
    if (!t || !t.dateTime) return;
    try {
      var lang = document.documentElement.lang;
      t.textContent = new Date(t.dateTime).toLocaleTimeString(lang ? [lang] : [], { hour: '2-digit', minute: '2-digit' });
    } catch (e) { /* keep the server's text */ }
  })();
  (function () {
    var KEY = 'helix.login.user';
    var form = document.getElementById('login');
    var user = document.getElementById('j_username');
    var store = null;
    try { store = window.sessionStorage; } catch (e) { /* storage blocked: the user retypes the name */ }
    if (form) form.addEventListener('submit', function () {
      user.value = user.value.trim();
      if (store) try { store.setItem(KEY, user.value); } catch (e) { /* ignore */ }
    });
    if (store) {
      var out = document.getElementById('signed-out');
      try {
        if (store.getItem('helix.signedOut')) {
          store.removeItem('helix.signedOut');
          if (out) out.hidden = false;
        }
      } catch (e) { /* ignore */ }
    }
    if (!store || !user) return;
    if (<%= loginError ? "true" : "false" %>) {
      var kept = null;
      try { kept = store.getItem(KEY); } catch (e) { /* ignore */ }
      if (kept && !user.value) {
        user.value = kept;
        var pass = document.getElementById('j_password');
        if (pass && pass.offsetParent !== null) pass.focus();
      }
    } else {
      try { store.removeItem(KEY); } catch (e) { /* ignore */ }
    }
  })();
</script>
</body>
</html>
