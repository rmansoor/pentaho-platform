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
package org.pentaho.platform.security.sso;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Presets for well-known OpenID Connect providers ({@code sso.registration.<id>.provider}). A preset
 * works out the issuer from the provider's own terms (an Entra tenant, an Okta domain, a Cognito user
 * pool...) and supplies the claims the provider really sends, where they differ from the plugin's
 * defaults. Anything set explicitly ({@code issuer-uri}, {@code user-name-claim}, {@code groups-claim})
 * wins over the preset.
 * <p>
 * {@code oidc} (the default) is any standards-compliant provider: it needs {@code issuer-uri}.
 */
public final class IdentityProviders {

  /** The tenants of Microsoft Entra ID that accept accounts from many organizations. */
  static final Set<String> ENTRA_MULTI_TENANT = Set.of( "common", "organizations" );
  /** Where an Entra multi-tenant discovery document's issuer has the signing tenant's id. */
  static final String ENTRA_TENANT_PLACEHOLDER = "{tenantid}";

  /** A provider kind and its defaults; a null default means "the plugin's own setting applies". */
  public enum Kind {
    OIDC( null, null ),
    KEYCLOAK( null, null ),
    ENTRA( null, null ),
    GOOGLE( "email", null ),
    OKTA( null, null ),
    AUTH0( "email", null ),
    COGNITO( "cognito:username", "cognito:groups" );

    /** The claim that names the user, when this provider does not send {@code preferred_username}. */
    public final String userNameClaim;
    /** The claim holding the user's groups, when this provider does not call it {@code groups}. */
    public final String groupsClaim;

    Kind( String userNameClaim, String groupsClaim ) {
      this.userNameClaim = userNameClaim;
      this.groupsClaim = groupsClaim;
    }

    public String id() {
      return name().toLowerCase( Locale.ROOT );
    }

    /** {@code azure} and {@code azure-ad} are accepted for Entra ID, its former name. */
    static Kind of( String value ) {
      String v = value == null ? "oidc" : value.trim().toLowerCase( Locale.ROOT );
      switch ( v ) {
        case "azure", "azure-ad", "azuread", "microsoft" -> {
          return ENTRA;
        }
        case "aws", "aws-cognito" -> {
          return COGNITO;
        }
        default -> {
          for ( Kind k : values() ) {
            if ( k.id().equals( v ) ) {
              return k;
            }
          }
          return null;
        }
      }
    }
  }

  private IdentityProviders() {
  }

  /**
   * The issuer for a registration that names a provider but no {@code issuer-uri}.
   *
   * @param kind   the provider
   * @param prefix {@code sso.registration.<id>.}, for messages
   * @param get    reads a registration property (the name after the prefix); null when unset
   * @throws IllegalStateException naming the missing property
   */
  static String issuer( Kind kind, String prefix, UnaryOperator<String> get ) {
    switch ( kind ) {
      case GOOGLE -> {
        return "https://accounts.google.com";
      }
      case ENTRA -> {
        String tenant = need( prefix, "tenant", get, "the directory (tenant) id, a verified domain, or organizations" );
        checkSegment( prefix + "tenant", tenant );
        String host = get.apply( "authority-host" );
        if ( host == null ) {
          host = "login.microsoftonline.com";
        }
        checkHost( prefix + "authority-host", host );
        return "https://" + host + "/" + tenant + "/v2.0";
      }
      case OKTA -> {
        String domain = need( prefix, "domain", get, "your Okta domain, e.g. example.okta.com" );
        checkHost( prefix + "domain", domain );
        String server = get.apply( "authorization-server" );
        if ( server == null ) {
          return "https://" + domain;
        }
        checkSegment( prefix + "authorization-server", server );
        return "https://" + domain + "/oauth2/" + server;
      }
      case AUTH0 -> {
        String domain = need( prefix, "domain", get, "your Auth0 domain, e.g. example.us.auth0.com" );
        checkHost( prefix + "domain", domain );
        // Auth0's issuer ends with a slash, and the issuer must match exactly
        return "https://" + domain + "/";
      }
      case COGNITO -> {
        String pool = need( prefix, "user-pool-id", get, "the user pool id, e.g. eu-west-1_AbCdEf123" );
        int underscore = pool.indexOf( '_' );
        if ( underscore <= 0 || !pool.matches( "[a-z0-9-]+_[A-Za-z0-9]+" ) ) {
          throw SsoSettings.invalid( prefix + "user-pool-id must look like <region>_<id>, e.g. eu-west-1_AbCdEf123" );
        }
        String region = get.apply( "region" );
        if ( region == null ) {
          region = pool.substring( 0, underscore );
        }
        checkSegment( prefix + "region", region );
        return "https://cognito-idp." + region + ".amazonaws.com/" + pool;
      }
      case KEYCLOAK -> {
        String base = need( prefix, "base-url", get, "the Keycloak server's URL, e.g. https://sso.example.com" );
        String realm = need( prefix, "realm", get, "the realm name" );
        checkSegment( prefix + "realm", realm );
        return ( base.endsWith( "/" ) ? base.substring( 0, base.length() - 1 ) : base ) + "/realms/" + realm;
      }
      default -> throw SsoSettings.invalid( prefix + "issuer-uri is required" );
    }
  }

  /** True for Google's issuer, whichever preset was used: one issuer for every Google account. */
  static boolean isGoogle( String issuerUri ) {
    if ( issuerUri == null ) {
      return false;
    }
    String i = issuerUri.endsWith( "/" ) ? issuerUri.substring( 0, issuerUri.length() - 1 ) : issuerUri;
    return i.equalsIgnoreCase( "https://accounts.google.com" ) || i.equalsIgnoreCase( "accounts.google.com" );
  }

  /**
   * True for a Microsoft Entra ID registration that accepts several organizations' accounts
   * ({@code tenant=organizations} or {@code common}): its tokens' issuer names the user's own tenant.
   */
  static boolean isEntraMultiTenant( String issuerUri ) {
    String tenant = entraTenant( issuerUri );
    return tenant != null && ENTRA_MULTI_TENANT.contains( tenant.toLowerCase( Locale.ROOT ) );
  }

  /** The tenant segment of an Entra v2.0 issuer ({@code https://<host>/<tenant>/v2.0}), else null. */
  static String entraTenant( String issuerUri ) {
    if ( issuerUri == null ) {
      return null;
    }
    java.util.regex.Matcher m = java.util.regex.Pattern
      .compile( "https://(login\\.microsoftonline\\.(?:com|us)|login\\.partner\\.microsoftonline\\.cn)/([^/]+)/v2\\.0/?" )
      .matcher( issuerUri );
    return m.matches() ? m.group( 2 ) : null;
  }

  /** Microsoft Graph's addresses, by the Entra sign-in host of the same cloud. */
  private static final Map<String, String> GRAPH_HOSTS = Map.of(
    "login.microsoftonline.com", "graph.microsoft.com",
    "login.microsoftonline.us", "graph.microsoft.us",
    "login.partner.microsoftonline.cn", "microsoftgraph.chinacloudapi.cn" );
  /** The US Government DoD cloud: the same sign-in host as GCC High, another Graph. */
  private static final String GRAPH_DOD = "dod-graph.microsoft.us";

  /**
   * The Microsoft Graph host for an Entra registration. Access tokens are sent there, so only
   * Microsoft's own addresses are accepted.
   *
   * @param prefix     {@code sso.registration.<id>.}, for messages
   * @param issuerUri  the registration's issuer, which names the cloud
   * @param configured {@code graph-host}, or null
   */
  static String graphHost( String prefix, String issuerUri, String configured ) {
    if ( configured != null ) {
      String host = configured.toLowerCase( Locale.ROOT );
      if ( !GRAPH_HOSTS.containsValue( host ) && !GRAPH_DOD.equals( host ) ) {
        throw SsoSettings.invalid( prefix + "graph-host must be one of Microsoft Graph's addresses: graph.microsoft.com,"
          + " graph.microsoft.us, " + GRAPH_DOD + " or microsoftgraph.chinacloudapi.cn" );
      }
      return host;
    }
    String host = entraTenant( issuerUri ) == null ? null : GRAPH_HOSTS.get( java.net.URI.create( issuerUri ).getHost() );
    if ( host == null ) {
      throw SsoSettings.invalid( prefix + "graph-groups needs " + prefix + "graph-host: the issuer " + issuerUri
        + " does not say which Microsoft cloud it is in" );
    }
    return host;
  }

  /** The issuer an Entra multi-tenant ID token must carry, given its {@code tid}: the template filled in. */
  static String entraIssuerFor( String configuredIssuer, String tenantId ) {
    String tenant = entraTenant( configuredIssuer );
    return configuredIssuer.replace( "/" + tenant + "/", "/" + tenantId + "/" );
  }

  /**
   * The issuer of Entra's v1.0 access tokens for a tenant, which an API gets unless its manifest asks for
   * version 2; null outside the global cloud, where {@code bearer-issuers} has to name it.
   */
  static String entraV1Issuer( String configuredIssuer, String tenantId ) {
    return configuredIssuer.startsWith( "https://login.microsoftonline.com/" ) ? "https://sts.windows.net/" + tenantId + "/" : null;
  }

  private static String need( String prefix, String name, UnaryOperator<String> get, String what ) {
    String value = get.apply( name );
    if ( value == null ) {
      throw SsoSettings.invalid( prefix + name + " is required for this provider (" + what + "), or set "
        + prefix + "issuer-uri" );
    }
    return value;
  }

  private static void checkHost( String key, String host ) {
    if ( !host.matches( "[A-Za-z0-9.-]+(:[0-9]{1,5})?" ) ) {
      throw SsoSettings.invalid( key + " must be a host name, without https:// or a path: " + host );
    }
  }

  private static void checkSegment( String key, String value ) {
    if ( !value.matches( "[A-Za-z0-9._-]+" ) ) {
      throw SsoSettings.invalid( key + " may only use letters, digits, '.', '_' and '-': " + value );
    }
  }
}
